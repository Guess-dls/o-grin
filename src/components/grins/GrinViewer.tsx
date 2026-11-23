
import { useCallback, useEffect, useRef, useState } from "react";
import {
  ChevronLeft,
  ChevronRight,
  Eye,
  Pause,
  Play,
  Send,
  Trash2,
  X,
  Megaphone,
  Loader2,
} from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { UserAvatar } from "@/components/Avatar";
import {
  EMOJIS,
  timeAgo,
  useGrinMedia,
  type Grin,
  type GrinGroup,
  type GrinProfile,
} from "./data";
import { Overlay } from "@/components/Overlay";

const IMAGE_MS = 5000;

export function GrinViewer({
  me,
  groups,
  start,
  onClose,
  onChanged,
}: {
  me: string;
  groups: GrinGroup[];
  start: number;
  onClose: () => void;
  onChanged: () => void;
}) {
  const [gi, setGi] = useState(start);
  const [ii, setIi] = useState(() => {
    const g = groups[start];
    if (!g) return 0;

    const firstUnseen =
      g.author.id === me
        ? -1
        : g.grins.findIndex((x) => !seenLocal.has(x.id));

    return firstUnseen >= 0 ? firstUnseen : 0;
  });

  const [paused, setPaused] = useState(false);
  const [held, setHeld] = useState(false);
  const [progress, setProgress] = useState(0);
  const [reply, setReply] = useState("");
  const [sheet, setSheet] = useState(false);
  const [burst, setBurst] = useState<string | null>(null);
  const [sending, setSending] = useState(false);
  const [deleting, setDeleting] = useState(false);

  const videoRef = useRef<HTMLVideoElement>(null);
  const elapsedRef = useRef(0);
  const advancedRef = useRef(false);
  const holdTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const longPressRef = useRef(false);

  const group = groups[gi];
  const grin = group?.grins[ii];
  const mine = group?.author.id === me;

  const stopped =
    paused || held || sheet || reply.length > 0 || sending || deleting;

  const next = useCallback(() => {
    if (!group) return onClose();

    if (ii < group.grins.length - 1) {
      setIi((v) => v + 1);
    } else if (gi < groups.length - 1) {
      setGi((v) => v + 1);
      setIi(0);
    } else {
      onClose();
    }
  }, [ii, gi, group, groups.length, onClose]);

  const prev = useCallback(() => {
    if (ii > 0) {
      setIi((v) => v - 1);
    } else if (gi > 0) {
      setGi((v) => v - 1);
      setIi(groups[gi - 1]!.grins.length - 1);
    } else {
      setProgress(0);
      elapsedRef.current = 0;
    }
  }, [ii, gi, groups]);

  // Reset progression when changing Grin
  useEffect(() => {
    elapsedRef.current = 0;
    advancedRef.current = false;
    setProgress(0);
  }, [gi, ii]);

  // Record views
  useEffect(() => {
    if (!grin || mine || seenLocal.has(grin.id)) return;

    seenLocal.add(grin.id);

    supabase
      .from("grin_views")
      .upsert(
        { grin_id: grin.id, viewer_id: me },
        {
          onConflict: "grin_id,viewer_id",
          ignoreDuplicates: true,
        }
      )
      .then(() => {});
  }, [grin, mine, me]);

  // Automatic progression for images and text
  useEffect(() => {
    if (!grin || grin.kind === "video" || stopped) return;

    let last = performance.now();
    let raf = 0;

    const tick = (now: number) => {
      const dt = now - last;
      last = now;

      elapsedRef.current += dt;

      const value = Math.min(elapsedRef.current / IMAGE_MS, 1);
      setProgress(value);

      if (value >= 1) {
        if (!advancedRef.current) {
          advancedRef.current = true;
          next();
        }
        return;
      }

      raf = requestAnimationFrame(tick);
    };

    raf = requestAnimationFrame(tick);

    return () => cancelAnimationFrame(raf);
  }, [grin?.id, grin?.kind, stopped, next]);

  // Video playback control
  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;

    if (stopped) {
      video.pause();
    } else {
      video.play().catch(() => {});
    }
  }, [stopped, grin?.id]);

  // Keyboard navigation
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement;

      if (
        target.tagName === "INPUT" ||
        target.tagName === "TEXTAREA" ||
        target.isContentEditable
      ) {
        return;
      }

      if (e.key === "ArrowRight") {
        e.preventDefault();
        next();
      } else if (e.key === "ArrowLeft") {
        e.preventDefault();
        prev();
      } else if (e.key === " ") {
        e.preventDefault();
        setPaused((p) => !p);
      } else if (e.key === "Escape") {
        onClose();
      }
    };

    window.addEventListener("keydown", onKey);

    return () => window.removeEventListener("keydown", onKey);
  }, [next, prev, onClose]);

  // Reaction animation cleanup
  useEffect(() => {
    if (!burst) return;

    const timer = setTimeout(() => setBurst(null), 1000);
    return () => clearTimeout(timer);
  }, [burst]);

  // Cleanup long press
  useEffect(() => {
    return () => {
      if (holdTimerRef.current) clearTimeout(holdTimerRef.current);
    };
  }, []);

  if (!group || !grin) return null;

  // Long press controls
  const startHold = () => {
    longPressRef.current = false;

    if (holdTimerRef.current) clearTimeout(holdTimerRef.current);

    holdTimerRef.current = setTimeout(() => {
      longPressRef.current = true;
      setHeld(true);
    }, 220);
  };

  const endHold = () => {
    if (holdTimerRef.current) {
      clearTimeout(holdTimerRef.current);
      holdTimerRef.current = null;
    }

    setHeld(false);
  };

  const handleTap = (direction: "prev" | "next") => {
    if (longPressRef.current) {
      longPressRef.current = false;
      return;
    }

    if (direction === "prev") prev();
    else next();
  };

  // Reactions
  const react = async (emoji: string) => {
    if (!navigator.onLine) {
      toast.error("Réaction disponible au retour du réseau");
      return;
    }

    setBurst(emoji);

    const { error } = await supabase
      .from("grin_reactions")
      .insert({
        grin_id: grin.id,
        user_id: me,
        emoji,
      });

    if (error) {
      toast.error("Réaction impossible");
    }
  };

  // Private reply
  const sendReply = async () => {
    const text = reply.trim();

    if (!text || sending) return;

    if (!navigator.onLine) {
      toast.error(
        "Répondez depuis la discussion pour mettre votre texte en attente"
      );
      return;
    }

    setSending(true);

    try {
      const { data: conv, error } = await supabase.rpc(
        "start_direct_conversation",
        { _other: group.author.id }
      );

      if (error || !conv) {
        toast.error("Envoi impossible");
        return;
      }

      const snippet =
        grin.kind === "text"
          ? `« ${grin.body.slice(0, 60)} »`
          : grin.kind === "video"
            ? "🎥 vidéo"
            : "📷 photo";

      const { error: messageError } = await supabase
        .from("messages")
        .insert({
          conversation_id: conv,
          sender_id: me,
          client_id: crypto.randomUUID(),
          body: `↪️ En réponse à ton Grin du jour (${snippet})\n${text}`,
        });

      if (messageError) {
        toast.error("Envoi impossible");
        return;
      }

      setReply("");
      toast.success("Réponse envoyée en privé");
    } finally {
      setSending(false);
    }
  };

  // Delete Grin
  const remove = async () => {
    if (!navigator.onLine) {
      toast.error("Suppression disponible au retour du réseau");
      return;
    }

    if (deleting) return;

    if (!confirm("Supprimer ce Grin ?")) return;

    setDeleting(true);

    try {
      const { error } = await supabase
        .from("daily_grins")
        .delete()
        .eq("id", grin.id);

      if (error) {
        toast.error("Suppression impossible");
        return;
      }

      if (grin.media_path) {
        const { error: storageError } = await supabase.storage
          .from("grins")
          .remove([grin.media_path]);

        if (storageError) {
          console.error("Grin media cleanup:", storageError);
        }
      }

      toast.success("Grin supprimé");
      onChanged();
      onClose();
    } finally {
      setDeleting(false);
    }
  };

  return (
    <Overlay className="fixed inset-0 z-50 flex items-center justify-center bg-background text-foreground animate-in fade-in duration-300">
      {/* Desktop navigation */}
      <button
        onClick={prev}
        aria-label="Grin précédent"
        className="absolute left-5 hidden h-12 w-12 items-center justify-center rounded-full border border-border bg-card/80 text-card-foreground backdrop-blur-xl transition-all hover:scale-110 hover:bg-secondary md:flex"
      >
        <ChevronLeft className="h-6 w-6" />
      </button>

      <button
        onClick={next}
        aria-label="Grin suivant"
        className="absolute right-5 hidden h-12 w-12 items-center justify-center rounded-full border border-border bg-card/80 text-card-foreground backdrop-blur-xl transition-all hover:scale-110 hover:bg-secondary md:flex"
      >
        <ChevronRight className="h-6 w-6" />
      </button>

      {/* Viewer */}
      <div
        key={grin.id}
        className="relative h-full w-full overflow-hidden bg-background animate-in zoom-in-95 fade-in duration-300 md:h-[92dvh] md:max-w-[min(440px,52dvh)] md:rounded-[28px] md:border md:border-border md:shadow-2xl"
      >
        <Content
          grin={grin}
          videoRef={videoRef}
          onVideoProgress={setProgress}
          onEnded={next}
        />

        {/* Tap zones */}
        <div
          className="absolute inset-0 z-10 flex touch-pan-y"
          onPointerDown={startHold}
          onPointerUp={endHold}
          onPointerCancel={endHold}
          onPointerLeave={endHold}
          onContextMenu={(e) => e.preventDefault()}
        >
          <button
            aria-label="Grin précédent"
            className="h-full w-1/3"
            onClick={() => handleTap("prev")}
          />
          <button
            aria-label="Grin suivant"
            className="h-full w-2/3"
            onClick={() => handleTap("next")}
          />
        </div>

        {/* Header */}
        <div className="pointer-events-none absolute inset-x-0 top-0 z-20 bg-gradient-to-b from-background/95 via-background/45 to-transparent px-3 pb-9 pt-[max(0.85rem,env(safe-area-inset-top))]">
          {/* Progress bars */}
          <div className="flex gap-1">
            {group.grins.map((g, k) => (
              <div
                key={g.id}
                className="h-[3px] flex-1 overflow-hidden rounded-full bg-foreground/25"
              >
                <div
                  className="h-full rounded-full bg-primary transition-[width] duration-100"
                  style={{
                    width: `${
                      (k < ii ? 1 : k === ii ? progress : 0) * 100
                    }%`,
                  }}
                />
              </div>
            ))}
          </div>

          {/* Profile and controls */}
          <div className="pointer-events-auto mt-4 flex items-center gap-3 text-foreground">
            <div className="rounded-full bg-gradient-to-tr from-primary to-primary-glow p-[2px]">
              <div className="rounded-full border-2 border-background">
                <UserAvatar
                  name={group.author.display_name}
                  url={group.author.avatar_url}
                  size={37}
                />
              </div>
            </div>

            <div className="min-w-0 flex-1">
              <div className="truncate text-sm font-bold">
                {mine ? "Mon Grin" : group.author.display_name}
              </div>
              <div className="text-[11px] text-muted-foreground">
                {timeAgo(grin.created_at)}
              </div>
            </div>

            <button
              onClick={() => setPaused((p) => !p)}
              aria-label={paused ? "Lecture" : "Pause"}
              className="flex h-10 w-10 items-center justify-center rounded-full border border-border bg-card/80 text-card-foreground backdrop-blur-xl transition-colors hover:bg-secondary"
            >
              {paused ? (
                <Play className="h-4 w-4" />
              ) : (
                <Pause className="h-4 w-4" />
              )}
            </button>

            {mine && (
              <button
                onClick={remove}
                disabled={deleting}
                aria-label="Supprimer ce Grin"
                className="flex h-10 w-10 items-center justify-center rounded-full border border-border bg-card/80 text-destructive backdrop-blur-xl transition-colors hover:bg-destructive/10 disabled:opacity-50"
              >
                {deleting ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : (
                  <Trash2 className="h-4 w-4" />
                )}
              </button>
            )}

            <button
              onClick={onClose}
              aria-label="Fermer"
              className="flex h-10 w-10 items-center justify-center rounded-full border border-border bg-card/80 text-card-foreground backdrop-blur-xl transition-colors hover:bg-secondary"
            >
              <X className="h-5 w-5" />
            </button>
          </div>
        </div>

        {/* Reaction animation */}
        {burst && (
          <div
            key={burst}
            className="pointer-events-none absolute inset-0 z-30 flex items-center justify-center text-8xl animate-in zoom-in-50 fade-in duration-300"
          >
            <span className="drop-shadow-2xl">{burst}</span>
          </div>
        )}

        {/* Bottom actions */}
        <div className="absolute inset-x-0 bottom-0 z-20 bg-gradient-to-t from-background/95 via-background/60 to-transparent px-3 pb-[max(1rem,env(safe-area-inset-bottom))] pt-12">
          {mine ? (
            <button
              onClick={() => setSheet(true)}
              aria-label="Vues et réactions"
              title="Vues et réactions"
              className="mx-auto flex h-12 w-12 items-center justify-center rounded-full border border-border bg-card/80 text-card-foreground shadow-lg backdrop-blur-xl transition-all hover:bg-secondary active:scale-95"
            >
              <Eye className="h-5 w-5 text-primary" />
            </button>
          ) : (
            <>
              {/* Emoji reactions */}
              <div className="mb-3 flex items-center justify-center gap-1.5">
                {EMOJIS.map((e) => (
                  <button
                    key={e}
                    onClick={() => react(e)}
                    aria-label={`Réagir ${e}`}
                    className="flex h-10 w-10 items-center justify-center rounded-full border border-border bg-card/80 text-xl backdrop-blur-lg transition-all duration-200 hover:scale-125 hover:bg-secondary active:scale-90"
                  >
                    {e}
                  </button>
                ))}
              </div>

              {/* Reply form */}
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  sendReply();
                }}
                className="flex items-center gap-2"
              >
                <div className="flex h-12 flex-1 items-center rounded-full border border-border bg-card/85 px-4 backdrop-blur-xl transition-all focus-within:border-primary focus-within:bg-card">
                  <input
                    value={reply}
                    onChange={(e) => setReply(e.target.value)}
                    placeholder={`Répondre à ${group.author.display_name}…`}
                    aria-label="Répondre en privé"
                    className="w-full bg-transparent text-sm text-foreground outline-none placeholder:text-muted-foreground"
                  />
                </div>

                <button
                  type="submit"
                  disabled={!reply.trim() || sending}
                  aria-label="Envoyer"
                  className="flex h-12 w-12 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground shadow-warm transition-all hover:scale-105 active:scale-90 disabled:opacity-40"
                >
                  {sending ? (
                    <Loader2 className="h-5 w-5 animate-spin" />
                  ) : (
                    <Send className="h-5 w-5" />
                  )}
                </button>
              </form>

              <p className="mt-2 text-center text-[10px] text-muted-foreground">
                Ta réponse sera envoyée en privé
              </p>
            </>
          )}
        </div>
      </div>

      {sheet && (
        <ViewsSheet
          grin={grin}
          onClose={() => setSheet(false)}
        />
      )}
    </Overlay>
  );
}

const seenLocal = new Set<string>();

// Media content
function Content({
  grin,
  videoRef,
  onVideoProgress,
  onEnded,
}: {
  grin: Grin;
  videoRef: React.RefObject<HTMLVideoElement | null>;
  onVideoProgress: (p: number) => void;
  onEnded: () => void;
}) {
  const url = useGrinMedia(grin.media_path);

  if (grin.kind === "text") {
    return (
      <div
        className="flex h-full w-full items-center justify-center p-8"
        style={{ background: grin.bg }}
      >
        <p
          className="whitespace-pre-wrap break-words text-center font-display text-3xl font-bold leading-snug"
          style={{ color: grin.text_color }}
        >
          {grin.body}
        </p>
      </div>
    );
  }

  return (
    <div className="flex h-full w-full items-center justify-center bg-background">
      {!url && (
        <div className="flex flex-col items-center gap-3 text-muted-foreground">
          <Loader2 className="h-8 w-8 animate-spin text-primary" />
          <span className="text-xs">Chargement du Grin...</span>
        </div>
      )}

      {url && grin.kind === "image" && (
        <img
          src={url}
          alt="Grin"
          className="h-full w-full object-contain"
          draggable={false}
        />
      )}

      {url && grin.kind === "video" && (
        <video
          ref={videoRef}
          src={url}
          autoPlay
          playsInline
          className="h-full w-full object-contain"
          onTimeUpdate={(e) => {
            const video = e.currentTarget;
            if (video.duration) {
              onVideoProgress(video.currentTime / video.duration);
            }
          }}
          onEnded={onEnded}
        />
      )}

      {grin.kind === "video" && grin.body && (
        <p
          className="pointer-events-none absolute inset-x-6 bottom-36 z-[5] whitespace-pre-wrap text-center text-2xl font-bold drop-shadow-lg"
          style={{ color: grin.text_color }}
        >
          {grin.body}
        </p>
      )}
    </div>
  );
}

// Views and reactions
function ViewsSheet({
  grin,
  onClose,
}: {
  grin: Grin;
  onClose: () => void;
}) {
  const [rows, setRows] = useState<
    { p: GrinProfile; at: string; emojis: string[] }[] | null
  >(null);

  useEffect(() => {
    let active = true;

    const load = async () => {
      const [{ data: views }, { data: reacts }] = await Promise.all([
        supabase
          .from("grin_views")
          .select(
            "viewed_at, profiles(id, username, display_name, avatar_url)"
          )
          .eq("grin_id", grin.id)
          .order("viewed_at", { ascending: false }),

        supabase
          .from("grin_reactions")
          .select("user_id, emoji")
          .eq("grin_id", grin.id),
      ]);

      if (!active) return;

      setRows(
        (views ?? [])
          .filter((v) => v.profiles)
          .map((v) => {
            const p = v.profiles as GrinProfile;

            return {
              p,
              at: v.viewed_at,
              emojis: (reacts ?? [])
                .filter((r) => r.user_id === p.id)
                .map((r) => r.emoji),
            };
          })
      );
    };

    load();

    const ch = supabase
      .channel(`gv-${grin.id}`)
      .on(
        "postgres_changes",
        {
          event: "INSERT",
          schema: "public",
          table: "grin_views",
          filter: `grin_id=eq.${grin.id}`,
        },
        load
      )
      .on(
        "postgres_changes",
        {
          event: "INSERT",
          schema: "public",
          table: "grin_reactions",
          filter: `grin_id=eq.${grin.id}`,
        },
        load
      )
      .subscribe();

    return () => {
      active = false;
      supabase.removeChannel(ch);
    };
  }, [grin.id]);

  return (
    <div
      className="fixed inset-0 z-[60] flex items-end justify-center bg-foreground/40 backdrop-blur-sm sm:items-center"
      onClick={onClose}
    >
      <div
        className="mx-auto flex max-h-[75dvh] w-full max-w-md flex-col overflow-hidden rounded-t-[28px] border border-border/50 bg-card shadow-2xl animate-in slide-in-from-bottom-8 sm:rounded-[28px]"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Sheet header */}
        <div className="flex items-center justify-between border-b border-border/60 px-5 py-4">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-2xl bg-primary/10 text-primary">
              <Eye className="h-5 w-5" />
            </div>

            <div>
              <h3 className="font-bold">
                {rows?.length ?? "…"} vue
                {(rows?.length ?? 0) > 1 ? "s" : ""}
              </h3>
              <p className="text-xs text-muted-foreground">
                Les personnes qui ont vu ton Grin
              </p>
            </div>
          </div>

          <button
            onClick={onClose}
            aria-label="Fermer"
            className="flex h-9 w-9 items-center justify-center rounded-full bg-secondary text-muted-foreground transition-colors hover:text-foreground"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Viewers */}
        <div className="min-h-0 flex-1 overflow-y-auto p-4">
          {rows === null && (
            <div className="flex justify-center py-10">
              <Loader2 className="h-6 w-6 animate-spin text-primary" />
            </div>
          )}

          {rows?.length === 0 && (
            <div className="flex flex-col items-center justify-center py-10 text-center">
              <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-full bg-secondary">
                <Eye className="h-6 w-6 text-muted-foreground" />
              </div>
              <p className="font-semibold">Pas encore de vues</p>
              <p className="mt-1 text-xs text-muted-foreground">
                Les personnes qui regarderont ton Grin apparaîtront ici.
              </p>
            </div>
          )}

          {rows?.map((r) => (
            <div
              key={r.p.id}
              className="flex items-center gap-3 rounded-2xl px-2 py-3 transition-colors hover:bg-secondary/60"
            >
              <UserAvatar
                name={r.p.display_name}
                url={r.p.avatar_url}
                size={42}
              />

              <div className="min-w-0 flex-1">
                <div className="truncate text-sm font-semibold">
                  {r.p.display_name}
                </div>
                <div className="text-xs text-muted-foreground">
                  {timeAgo(r.at)}
                </div>
              </div>

              <span className="text-xl">
                {r.emojis.slice(-3).join("")}
              </span>
            </div>
          ))}
        </div>

        <div className="border-t border-border/50 px-5 py-3">
          <div className="flex items-center justify-center gap-2 text-[11px] text-muted-foreground">
            <Megaphone className="h-3.5 w-3.5 text-primary" />
            Ton Grin, tes moments, tes contacts.
          </div>
        </div>
      </div>
    </div>
  );
}
