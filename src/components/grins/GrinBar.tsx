
import { useCallback, useEffect, useRef, useState } from "react";
import { Plus, SlidersHorizontal, Megaphone, ChevronRight } from "lucide-react";
import { Link, useNavigate } from "@tanstack/react-router";
import { supabase } from "@/integrations/supabase/client";
import { UserAvatar } from "@/components/Avatar";
import {
  grinNotifsOn,
  loadGrinGroups,
  type GrinGroup,
  type GrinProfile,
} from "./data";
import { GrinViewer } from "./GrinViewer";
import { GrinPrivacy } from "./GrinPrivacy";

export function GrinBar({
  me,
  myProfile,
}: {
  me: string;
  myProfile: GrinProfile | null;
}) {
  const [groups, setGroups] = useState<GrinGroup[]>([]);
  const [open, setOpen] = useState<number | null>(null);
  const [privacy, setPrivacy] = useState(false);
  const notified = useRef(new Set<string>());
  const navigate = useNavigate();

  const goCompose = () =>
    navigate({ to: "/grins", search: { composer: "1" } });

  const load = useCallback(async () => {
    setGroups(await loadGrinGroups(me));
  }, [me]);

  useEffect(() => {
    load();

    const ch = supabase
      .channel(`grins-${me}`)
      .on(
        "postgres_changes",
        { event: "INSERT", schema: "public", table: "daily_grins" },
        (p) => {
          const g = p.new as { id: string; author_id: string };

          load();

          if (
            g.author_id !== me &&
            grinNotifsOn() &&
            typeof Notification !== "undefined" &&
            Notification.permission === "granted" &&
            !notified.current.has(g.id)
          ) {
            notified.current.add(g.id);
            new Notification("Grin du jour", {
              body: "Un contact vient de publier un nouveau Grin",
              icon: "/favicon.png",
            });
          }
        }
      )
      .on(
        "postgres_changes",
        { event: "DELETE", schema: "public", table: "daily_grins" },
        load
      )
      .subscribe();

    const timer = setInterval(load, 60_000);

    return () => {
      supabase.removeChannel(ch);
      clearInterval(timer);
    };
  }, [load, me]);

  const mineIdx = groups.findIndex((g) => g.author.id === me);

  const others = groups
    .map((g, i) => ({ g, i }))
    .filter(({ g }) => g.author.id !== me);

  const newCount = others.filter(({ g }) => g.unseen).length;

  return (
    <section
      aria-label="Grin du jour"
      className="relative mb-5 overflow-hidden rounded-3xl border border-border/60 bg-card shadow-sm"
    >
      {/* Header */}
      <div className="flex items-center justify-between px-4 pb-3 pt-4">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl bg-primary/10 text-primary">
            <Megaphone className="h-5 w-5" />
          </div>

          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <h2 className="font-display text-base font-bold tracking-tight">
                Grin du jour
              </h2>

              {newCount > 0 && (
                <span className="rounded-full bg-primary px-2 py-0.5 text-[10px] font-bold text-primary-foreground">
                  {newCount} nouveau{newCount > 1 ? "x" : ""}
                </span>
              )}
            </div>

            <p className="text-[11px] text-muted-foreground">
              Les moments de tes contacts
            </p>
          </div>
        </div>

        <div className="flex shrink-0 items-center gap-1">
          <Link
            to="/grins"
            aria-label="Voir tous les Grins"
            title="Voir tous les Grins"
            className="flex h-9 w-9 items-center justify-center rounded-full text-primary transition-colors hover:bg-primary/10"
          >
            <ChevronRight className="h-4 w-4" />
          </Link>

          <button
            onClick={() => setPrivacy(true)}
            aria-label="Confidentialité des Grins"
            className="flex h-9 w-9 items-center justify-center rounded-xl text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground"
          >
            <SlidersHorizontal className="h-4 w-4" />
          </button>
        </div>
      </div>

      {/* Stories */}
      <div className="flex gap-4 overflow-x-auto px-4 pb-4 pt-1 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        {/* My Grin */}
        <div className="flex w-[70px] shrink-0 flex-col items-center gap-2">
          <div className="relative">
            <button
              onClick={() =>
                mineIdx >= 0 ? setOpen(mineIdx) : goCompose()
              }
              aria-label="Voir mon Grin"
              className="rounded-full transition-transform active:scale-95"
            >
              <Ring active={mineIdx >= 0} seen={false}>
                <UserAvatar
                  name={myProfile?.display_name ?? "Moi"}
                  url={myProfile?.avatar_url}
                  size={58}
                />
              </Ring>
            </button>

            <button
              onClick={goCompose}
              aria-label="Publier un Grin"
              className="absolute -bottom-0.5 -right-0.5 flex h-7 w-7 items-center justify-center rounded-full border-[3px] border-card bg-primary text-primary-foreground shadow-md transition-transform hover:scale-110 active:scale-90"
            >
              <Plus className="h-3.5 w-3.5" strokeWidth={3} />
            </button>
          </div>

          <span className="w-full truncate text-center text-[11px] font-semibold">
            Mon Grin
          </span>
        </div>

        {/* Contacts */}
        {others.map(({ g, i }) => (
          <button
            key={g.author.id}
            onClick={() => setOpen(i)}
            className="group flex w-[70px] shrink-0 flex-col items-center gap-2 animate-in fade-in zoom-in-95"
          >
            <div className="transition-transform duration-200 group-hover:scale-105 group-active:scale-95">
              <Ring active seen={!g.unseen}>
                <UserAvatar
                  name={g.author.display_name}
                  url={g.author.avatar_url}
                  size={58}
                />
              </Ring>
            </div>

            <span
              className={`w-full truncate text-center text-[11px] ${
                g.unseen
                  ? "font-bold text-foreground"
                  : "font-medium text-muted-foreground"
              }`}
            >
              {g.author.display_name}
            </span>
          </button>
        ))}

        {others.length === 0 && (
          <button
            onClick={goCompose}
            aria-label="Partage ton premier moment"
            title="Partage ton premier moment"
            className="flex min-w-[72px] items-center justify-center rounded-2xl border border-dashed border-border px-3 py-5 transition-colors hover:border-primary/50 hover:bg-primary/5"
          >
            <Megaphone className="h-5 w-5 text-primary" />
          </button>
        )}
      </div>

      {open !== null && groups[open] && (
        <GrinViewer
          me={me}
          groups={groups}
          start={open}
          onClose={() => {
            setOpen(null);
            load();
          }}
          onChanged={load}
        />
      )}

      {privacy && (
        <GrinPrivacy
          me={me}
          onClose={() => setPrivacy(false)}
        />
      )}
    </section>
  );
}

function Ring({
  active,
  seen,
  children,
}: {
  active: boolean;
  seen: boolean;
  children: React.ReactNode;
}) {
  return (
    <span
      className={`block rounded-full p-[3px] transition-all duration-300 ${
        active
          ? seen
            ? "bg-muted-foreground/30"
            : "bg-gradient-to-tr from-primary via-primary-glow to-primary shadow-warm"
          : "bg-border"
      }`}
    >
      <span className="block rounded-full bg-card p-[2px]">
        {children}
      </span>
    </span>
  );
}