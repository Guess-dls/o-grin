
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useCallback, useEffect, useState } from "react";
import {
  Languages,
  MessageCirclePlus,
  Search,
  Settings,
  X,
  ArrowRight,
  Loader2,
  MessageSquare,
  Users,
  Send,
  Archive,
} from "lucide-react";
import { Switch } from "@/components/ui/switch";
import { LANGUAGES, useTranslateSettings } from "@/lib/translate-settings";
import { toast } from "sonner";
import type { Session } from "@supabase/supabase-js";
import { supabase } from "@/integrations/supabase/client";
import { RequireAuth } from "@/lib/auth";
import { UserAvatar } from "@/components/Avatar";
import { Input } from "@/components/ui/input";
import { GrinBar } from "@/components/grins/GrinBar";
import { BottomNav } from "@/components/BottomNav";
import logo from "@/assets/logo-fond-transparent.png";
import { readOfflineSnapshot, writeOfflineSnapshot } from "@/lib/offline-store";

export const Route = createFileRoute("/chats")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
      { title: "Discussions — O'Grin" },
      { name: "description", content: "Vos conversations O'Grin." },
      { property: "og:title", content: "Discussions — O'Grin" },
      { property: "og:description", content: "Vos conversations O'Grin." },
    ],
  }),
  component: () => <RequireAuth>{(s) => <Chats session={s} />}</RequireAuth>,
});

type Profile = {
  id: string;
  username: string;
  display_name: string;
  avatar_url: string | null;
};

type Row = {
  id: string;
  other: Profile | null;
  last: string | null;
  lastAt: string;
  unread: boolean;
  archived: boolean;
  pinned: boolean;
};

function Chats({ session }: { session: Session }) {
  const me = session.user.id;
  const navigate = useNavigate();

  const [rows, setRows] = useState<Row[] | null>(null);
  const [filter, setFilter] = useState("");
  const [picking, setPicking] = useState(false);
  const [langOpen, setLangOpen] = useState(false);
  const [tr, setTr] = useTranslateSettings();
  const [myProfile, setMyProfile] = useState<Profile | null>(null);

  useEffect(() => {
    let alive = true;

    readOfflineSnapshot<Profile>(me, "my-profile")
      .then((cached) => {
        if (alive && cached) setMyProfile(cached);
      })
      .catch(() => {});

    if (navigator.onLine) {
      supabase
        .from("profiles")
        .select("id, username, display_name, avatar_url")
        .eq("id", me)
        .maybeSingle()
        .then(({ data }) => {
          if (!alive || !data) return;
          setMyProfile(data);
          void writeOfflineSnapshot(me, "my-profile", data).catch(() => {});
        });
    }

    return () => {
      alive = false;
    };
  }, [me]);

  const load = useCallback(async () => {
    const cached = await readOfflineSnapshot<Row[]>(me, "chat-list").catch(
      () => null
    );

    if (cached) setRows(cached);

    if (!navigator.onLine) {
      if (!cached) setRows([]);
      return;
    }

    const { data: mine, error } = await supabase
      .from("conversation_members")
      .select("conversation_id, last_read_at, conversations(last_message_at)")
      .eq("user_id", me);

    if (error) {
      if (!cached) toast.error("Impossible de charger les discussions");
      return;
    }

    const ids = (mine ?? []).map((member) => member.conversation_id);

    if (!ids.length) {
      setRows([]);
      await writeOfflineSnapshot(me, "chat-list", []).catch(() => {});
      return;
    }

    const [{ data: members }, { data: msgs }, { data: preferences }] =
      await Promise.all([
        supabase
          .from("conversation_members")
          .select(
            "conversation_id, profiles(id, username, display_name, avatar_url)"
          )
          .in("conversation_id", ids)
          .neq("user_id", me),

        supabase
          .from("messages")
          .select(
            "conversation_id, body, sender_id, created_at, attachment_kind, view_once, deleted_at"
          )
          .in("conversation_id", ids)
          .order("created_at", { ascending: false })
          .limit(500),

        supabase
          .from("conversation_preferences")
          .select("conversation_id, archived, pinned")
          .eq("user_id", me),
      ]);

    const out: Row[] = (mine ?? []).map((member) => {
      const settings = preferences?.find(
        (item) => item.conversation_id === member.conversation_id
      );

      const last = msgs?.find(
        (message) => message.conversation_id === member.conversation_id
      );

      const other = members?.find(
        (item) => item.conversation_id === member.conversation_id
      )?.profiles as Profile | undefined;

      return {
        archived: settings?.archived ?? false,
        pinned: settings?.pinned ?? false,
        id: member.conversation_id,
        other: other ?? null,
        last: last
          ? last.deleted_at
            ? "Message supprimé"
            : last.body || preview(last.attachment_kind, last.view_once)
          : null,
        lastAt:
          (member.conversations as { last_message_at: string } | null)
            ?.last_message_at ?? "",
        unread:
          !!last &&
          last.sender_id !== me &&
          last.created_at > member.last_read_at,
      };
    });

    out.sort(
      (a, b) =>
        Number(b.pinned) - Number(a.pinned) ||
        b.lastAt.localeCompare(a.lastAt)
    );

    setRows(out);
    await writeOfflineSnapshot(me, "chat-list", out).catch(() => {});
  }, [me]);

  useEffect(() => {
    load();

    const channel = supabase
      .channel(`chats-${me}`)
      .on(
        "postgres_changes",
        { event: "INSERT", schema: "public", table: "messages" },
        () => load()
      )
      .on(
        "postgres_changes",
        { event: "*", schema: "public", table: "conversation_members" },
        () => load()
      )
      .on(
        "postgres_changes",
        {
          event: "*",
          schema: "public",
          table: "conversation_preferences",
        },
        () => load()
      )
      .subscribe();

    return () => {
      supabase.removeChannel(channel);
    };
  }, [load, me]);

  const shown = (rows ?? [])
    .filter((row) => !row.archived)
    .filter((row) => {
      const query = filter.toLowerCase().trim();

      return (
        !query ||
        row.other?.display_name.toLowerCase().includes(query) ||
        row.other?.username.toLowerCase().includes(query)
      );
    });

  const unreadCount = shown.filter((row) => row.unread).length;

  return (
    <main className="mx-auto flex min-h-dvh max-w-2xl flex-col overflow-hidden bg-background text-foreground">
      {/* Header */}
      <header className="sticky top-0 z-10 border-b border-foreground/[0.06] bg-background/95 px-5 pb-4 pt-5 backdrop-blur-xl">
        <div className="mb-5 flex items-center gap-3">
          <img
            src={logo}
            alt="O'Grin"
            className="h-10 w-10 rounded-xl object-cover shadow-lg"
          />

          <div className="min-w-0 flex-1">
            <h1 className="text-xl font-bold tracking-tight">Discussions</h1>
            <p className="text-[11px] text-foreground/40">
              Vos conversations en un seul endroit
            </p>
          </div>

          <button
            onClick={() => setLangOpen((value) => !value)}
            aria-label="Traduction automatique"
            className={`relative flex h-10 w-10 items-center justify-center rounded-xl border transition ${
              tr.on
                ? "border-primary/30 bg-primary/10 text-primary"
                : "border-foreground/[0.07] bg-foreground/[0.03] text-foreground/60 hover:bg-foreground/[0.07]"
            }`}
          >
            <Languages className="h-5 w-5" />
            {tr.on && (
              <span className="absolute right-2 top-2 h-2 w-2 rounded-full bg-primary" />
            )}
          </button>

          <Link
            to="/settings"
            aria-label="Paramètres"
            className="flex h-10 w-10 items-center justify-center rounded-xl border border-foreground/[0.07] bg-foreground/[0.03] text-foreground/60 transition hover:bg-foreground/[0.07] hover:text-foreground"
          >
            <Settings className="h-5 w-5" />
          </Link>
        </div>

        {/* Translation settings */}
        {langOpen && (
          <div className="mb-4 space-y-4 rounded-2xl border border-foreground/[0.08] bg-card p-4 shadow-xl animate-in fade-in slide-in-from-top-2">
            <div className="flex items-center justify-between gap-3">
              <div>
                <p className="text-sm font-semibold">Traduction automatique</p>
                <p className="mt-0.5 text-[11px] text-foreground/40">
                  Traduire vos conversations
                </p>
              </div>
              <Switch
                checked={tr.on}
                onCheckedChange={(on) => setTr({ on })}
                aria-label="Activer la traduction"
              />
            </div>

            <div className="h-px bg-foreground/[0.07]" />

            <label className="flex items-center justify-between gap-3 text-xs text-foreground/60">
              Ma langue (messages reçus)
              <select
                value={tr.lang}
                onChange={(event) => setTr({ lang: event.target.value })}
                className="h-10 max-w-[140px] rounded-xl border border-foreground/10 bg-muted px-3 text-sm text-foreground outline-none focus:border-primary"
              >
                {LANGUAGES.map((language) => (
                  <option key={language.code} value={language.code}>
                    {language.label}
                  </option>
                ))}
              </select>
            </label>

            <label className="flex items-center justify-between gap-3 text-xs text-foreground/60">
              Langue de mes envois
              <select
                value={tr.out}
                onChange={(event) => setTr({ out: event.target.value })}
                className="h-10 max-w-[140px] rounded-xl border border-foreground/10 bg-muted px-3 text-sm text-foreground outline-none focus:border-primary"
              >
                {LANGUAGES.map((language) => (
                  <option key={language.code} value={language.code}>
                    {language.label}
                  </option>
                ))}
              </select>
            </label>
          </div>
        )}

        {/* Grins */}
        <div className="mb-4">
          <GrinBar me={me} myProfile={myProfile} />
        </div>

        {/* Search */}
        <div className="relative">
          <Search className="absolute left-4 top-1/2 h-4 w-4 -translate-y-1/2 text-foreground/35" />
          <Input
            aria-label="Rechercher une discussion"
            placeholder="Rechercher une discussion..."
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
            className="h-12 rounded-2xl border border-foreground/[0.07] bg-foreground/[0.04] pl-11 text-sm text-foreground placeholder:text-foreground/30 focus-visible:ring-primary/40"
          />
          {filter && (
            <button
              onClick={() => setFilter("")}
              aria-label="Effacer la recherche"
              className="absolute right-3 top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-full text-foreground/40 hover:bg-foreground/10 hover:text-foreground"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>
      </header>

      {/* Archived conversations */}
      {!!rows?.some((row) => row.archived) && (
        <Link
          to="/settings/$section"
          params={{ section: "storage" }}
          className="mx-5 mt-4 flex items-center gap-3 rounded-2xl border border-foreground/[0.07] bg-foreground/[0.03] px-4 py-3 text-sm text-foreground/70 transition hover:bg-foreground/[0.06]"
        >
          <Archive className="h-4 w-4 text-primary" />
          <span className="flex-1 font-medium">Discussions archivées</span>
          <ArrowRight className="h-4 w-4 text-foreground/30" />
        </Link>
      )}

      {/* Conversation list */}
      <section className="flex-1 px-3 pb-32 pt-4">
        <div className="mb-3 flex items-center justify-between px-2">
          <div>
            <h2 className="text-xs font-bold uppercase tracking-[0.15em] text-foreground/40">
              Messages
            </h2>
            <p className="mt-1 text-[11px] text-foreground/30">
              {shown.length} conversation{shown.length > 1 ? "s" : ""}
            </p>
          </div>

          {unreadCount > 0 && (
            <span className="rounded-full border border-primary/20 bg-primary/10 px-3 py-1 text-[11px] font-bold text-primary">
              {unreadCount} non lu{unreadCount > 1 ? "s" : ""}
            </span>
          )}
        </div>

        <ul className="space-y-1">
          {rows === null && (
            <li className="flex flex-col items-center gap-3 py-16 text-foreground/40">
              <Loader2 className="h-6 w-6 animate-spin text-primary" />
              <span className="text-sm">Chargement des discussions...</span>
            </li>
          )}

          {rows?.length === 0 && (
            <li className="flex flex-col items-center px-6 py-16 text-center">
              <div className="mb-4 flex h-16 w-16 items-center justify-center rounded-3xl border border-foreground/[0.08] bg-foreground/[0.03]">
                <MessageSquare className="h-7 w-7 text-primary" />
              </div>
              <h3 className="text-base font-semibold">Aucune discussion</h3>
              <p className="mt-2 max-w-[240px] text-xs leading-relaxed text-foreground/40">
                Commencez une nouvelle conversation pour échanger avec vos contacts.
              </p>
              <button
                onClick={() => setPicking(true)}
                aria-label="Nouvelle discussion"
                title="Nouvelle discussion"
                className="mt-5 flex h-12 w-12 items-center justify-center rounded-full bg-primary text-primary-foreground transition hover:bg-primary/90"
              >
                <MessageCirclePlus className="h-5 w-5" />
              </button>
            </li>
          )}

          {rows !== null && rows.length > 0 && shown.length === 0 && (
            <li className="py-14 text-center">
              <Search className="mx-auto mb-3 h-7 w-7 text-foreground/20" />
              <p className="text-sm font-medium text-foreground/60">
                Aucun résultat
              </p>
              <p className="mt-1 text-xs text-foreground/30">
                Essayez un autre nom ou identifiant.
              </p>
            </li>
          )}

          {shown.map((row) => (
            <li key={row.id}>
              <Link
                to="/chat/$id"
                params={{ id: row.id }}
                className={`group flex items-center gap-3 rounded-2xl border px-3 py-3 transition-all ${
                  row.unread
                    ? "border-primary/15 bg-primary/[0.045] hover:bg-primary/[0.08]"
                    : "border-transparent hover:border-foreground/[0.05] hover:bg-foreground/[0.035]"
                }`}
              >
                <div className="relative shrink-0">
                  <UserAvatar
                    name={row.other?.display_name ?? "?"}
                    url={row.other?.avatar_url}
                    size={52}
                  />
                  {row.unread && (
                    <span className="absolute -right-0.5 -top-0.5 h-3 w-3 rounded-full border-2 border-background bg-primary" />
                  )}
                </div>

                <div className="min-w-0 flex-1">
                  <div className="mb-1 flex items-center justify-between gap-2">
                    <span
                      className={`truncate text-sm ${
                        row.unread
                          ? "font-bold text-foreground"
                          : "font-semibold text-foreground/85"
                      }`}
                    >
                      {row.other?.display_name ?? "Compte supprimé"}
                    </span>

                    <span
                      className={`shrink-0 text-[10px] ${
                        row.unread
                          ? "font-semibold text-primary"
                          : "text-foreground/30"
                      }`}
                    >
                      {fmt(row.lastAt)}
                    </span>
                  </div>

                  <div className="flex items-center gap-2">
                    <span
                      className={`truncate text-xs ${
                        row.unread
                          ? "font-medium text-foreground/75"
                          : "text-foreground/40"
                      }`}
                    >
                      {row.last ?? "Nouvelle discussion"}
                    </span>

                    {row.pinned && (
                      <span className="shrink-0 text-[10px] text-primary">
                        Épinglée
                      </span>
                    )}
                  </div>
                </div>

                <ArrowRight className="h-4 w-4 shrink-0 text-foreground/0 transition group-hover:text-foreground/30" />
              </Link>
            </li>
          ))}
        </ul>
      </section>

      {/* New conversation button */}
      <button
        onClick={() => setPicking(true)}
        aria-label="Nouvelle discussion"
        className="fixed bottom-24 right-5 z-10 flex h-14 w-14 items-center justify-center rounded-2xl bg-primary text-primary-foreground shadow-warm transition-all hover:scale-105 active:scale-95"
      >
        <MessageCirclePlus className="h-6 w-6" />
      </button>

      {picking && (
        <NewChat
          me={me}
          onClose={() => setPicking(false)}
          onPick={async (id) => {
            const { data, error } = await supabase.rpc(
              "start_direct_conversation",
              { _other: id }
            );

            if (error || !data) {
              toast.error("Impossible d'ouvrir la discussion");
              return;
            }

            navigate({ to: "/chat/$id", params: { id: data } });
          }}
        />
      )}

      <BottomNav />
    </main>
  );
}

function NewChat({
  me,
  onClose,
  onPick,
}: {
  me: string;
  onClose: () => void;
  onPick: (id: string) => void;
}) {
  const [q, setQ] = useState("");
  const [res, setRes] = useState<Profile[]>([]);
  const [searching, setSearching] = useState(false);

  useEffect(() => {
    const term = q.trim();

    if (term.length < 2 || term.length > 80) {
      setRes([]);
      setSearching(false);
      return;
    }

    let active = true;

    const timeout = setTimeout(async () => {
      setSearching(true);

      const { data, error } = await supabase.rpc(
        "search_contact_profiles",
        { _term: term }
      );

      if (!active) return;

      if (error) {
        toast.error("Recherche indisponible");
        setRes([]);
      } else {
        setRes(data ?? []);
      }

      setSearching(false);
    }, 300);

    return () => {
      active = false;
      clearTimeout(timeout);
    };
  }, [q, me]);

  return (
    <div className="fixed inset-0 z-30 flex flex-col bg-background text-foreground animate-in fade-in duration-200">
      <div className="mx-auto flex w-full max-w-2xl items-center gap-3 border-b border-foreground/[0.07] px-5 pb-4 pt-5">
        <button
          onClick={onClose}
          aria-label="Fermer"
          className="flex h-10 w-10 items-center justify-center rounded-xl border border-foreground/[0.08] bg-foreground/[0.04] text-foreground/60 transition hover:bg-foreground/10 hover:text-foreground"
        >
          <X className="h-5 w-5" />
        </button>

        <div className="flex-1">
          <h2 className="text-lg font-bold">Nouvelle discussion</h2>
          <p className="text-[11px] text-foreground/40">
            Retrouvez un contact sur O'Grin
          </p>
        </div>
        <Users className="h-5 w-5 text-primary" />
      </div>

      <div className="mx-auto w-full max-w-2xl px-5 py-4">
        <div className="relative">
          <Search className="absolute left-4 top-1/2 h-4 w-4 -translate-y-1/2 text-foreground/35" />
          <Input
            autoFocus
            aria-label="Identifiant ou nom"
            placeholder="Rechercher par nom ou identifiant..."
            value={q}
            onChange={(event) => setQ(event.target.value)}
            className="h-12 rounded-2xl border border-foreground/[0.08] bg-foreground/[0.04] pl-11 text-sm text-foreground placeholder:text-foreground/30 focus-visible:ring-primary/40"
          />
        </div>
        <p className="mt-2 px-2 text-[10px] text-foreground/30">
          Saisissez au moins 2 caractères.
        </p>
      </div>

      <ul className="mx-auto w-full max-w-2xl flex-1 overflow-y-auto px-3 pb-8">
        {searching && (
          <li className="flex flex-col items-center gap-2 py-12 text-foreground/40">
            <Loader2 className="h-5 w-5 animate-spin text-primary" />
            <span className="text-xs">Recherche en cours...</span>
          </li>
        )}

        {!searching && q.trim().length >= 2 && res.length === 0 && (
          <li className="py-12 text-center">
            <Users className="mx-auto mb-3 h-7 w-7 text-foreground/20" />
            <p className="text-sm text-foreground/60">Aucun contact trouvé</p>
            <p className="mt-1 text-xs text-foreground/30">
              Vérifiez le nom ou l'identifiant.
            </p>
          </li>
        )}

        {res.map((profile) => (
          <li key={profile.id}>
            <button
              onClick={() => onPick(profile.id)}
              className="group flex w-full items-center gap-3 rounded-2xl px-3 py-3 text-left transition hover:bg-foreground/[0.05]"
            >
              <UserAvatar
                name={profile.display_name}
                url={profile.avatar_url}
                size={48}
              />

              <div className="min-w-0 flex-1">
                <div className="truncate text-sm font-semibold text-foreground/90">
                  {profile.display_name}
                </div>
                <div className="mt-0.5 truncate text-xs text-foreground/40">
                  @{profile.username}
                </div>
              </div>

              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-primary/10 text-primary transition group-hover:bg-primary group-hover:text-primary-foreground">
                <Send className="h-4 w-4" />
              </div>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}

function fmt(iso: string) {
  if (!iso) return "";

  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";

  const now = new Date();

  return date.toDateString() === now.toDateString()
    ? date.toLocaleTimeString("fr-FR", {
        hour: "2-digit",
        minute: "2-digit",
      })
    : date.toLocaleDateString("fr-FR", {
        day: "2-digit",
        month: "2-digit",
      });
}

function preview(kind: string | null, once: boolean) {
  if (once) return "Instantané";
  return kind === "image"
    ? "Photo"
    : kind === "video"
      ? "Vidéo"
      : kind === "audio"
        ? "Message vocal"
        : "Document";
}
