import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useCallback, useEffect, useState } from "react";
import { Megaphone, SlidersHorizontal, Plus } from "lucide-react";
import type { Session } from "@supabase/supabase-js";
import { supabase } from "@/integrations/supabase/client";
import { RequireAuth } from "@/lib/auth";
import { UserAvatar } from "@/components/Avatar";
import { BottomNav } from "@/components/BottomNav";
import { loadGrinGroups, timeAgo, useGrinMedia, type GrinGroup, type GrinProfile } from "@/components/grins/data";
import { GrinViewer } from "@/components/grins/GrinViewer";
import { GrinComposer } from "@/components/grins/GrinComposer";
import { GrinPrivacy } from "@/components/grins/GrinPrivacy";
import { readOfflineSnapshot, writeOfflineSnapshot } from "@/lib/offline-store";

export const Route = createFileRoute("/grins")({
  ssr: false,
  staticData: { sitemap: false },
  validateSearch: (search: Record<string, unknown>): { composer?: "1" } =>
    search["composer"] === "1" ? { composer: "1" } : {},
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { title: "Grin du jour — O'Grin" },
      { name: "description", content: "Les moments du jour partagés par vos contacts." },
      { property: "og:title", content: "Grin du jour — O'Grin" },
      { property: "og:description", content: "Les moments du jour partagés par vos contacts." },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
    ],
  }),
  component: () => <RequireAuth>{(s) => <Grins session={s} />}</RequireAuth>,
});

function Grins({ session }: { session: Session }) {
  const me = session.user.id;
  const { composer } = Route.useSearch();
  const navigate = useNavigate();
  const [groups, setGroups] = useState<GrinGroup[] | null>(null);
  const [myProfile, setMyProfile] = useState<GrinProfile | null>(null);
  const [open, setOpen] = useState<number | null>(null);
  const [composing, setComposing] = useState(false);
  const [privacy, setPrivacy] = useState(false);

  // Arriving from the Discussions screen with ?composer=1 opens the editor right away.
  useEffect(() => {
    if (composer !== "1") return;
    setComposing(true);
    navigate({ to: "/grins", search: {}, replace: true });
  }, [composer, navigate]);

  const load = useCallback(async () => setGroups(await loadGrinGroups(me)), [me]);
  useEffect(() => {
    load();
    readOfflineSnapshot<GrinProfile>(me, "my-profile").then((cached) => { if (cached) setMyProfile(cached); }).catch(() => {});
    if (navigator.onLine) supabase.from("profiles").select("id, username, display_name, avatar_url").eq("id", me).maybeSingle().then(({ data }) => {
      if (!data) return;
      setMyProfile(data);
      void writeOfflineSnapshot(me, "my-profile", data).catch(() => {});
    });
    const ch = supabase.channel(`grins-page-${Math.random().toString(36).slice(2)}`)
      .on("postgres_changes", { event: "*", schema: "public", table: "daily_grins" }, () => load())
      .subscribe();
    const t = setInterval(load, 60_000);
    return () => { supabase.removeChannel(ch); clearInterval(t); };
  }, [load, me]);

  const all = groups ?? [];
  const mineIdx = all.findIndex((g) => g.author.id === me);
  const others = all.map((g, i) => ({ g, i })).filter(({ g }) => g.author.id !== me);
  const fresh = others.filter(({ g }) => g.unseen);
  const seen = others.filter(({ g }) => !g.unseen);

  return (
    <main className="mx-auto min-h-dvh max-w-5xl overflow-x-hidden bg-background px-4 pb-28 sm:px-6 pt-5">
      <header className="mb-5 flex items-center gap-2">
  <h1 className="flex flex-1 items-center gap-2.5 min-w-0 text-xl font-bold sm:text-2xl">
    <span className="truncate">Grin du jour</span>
    <Megaphone className="h-6 w-6 text-primary" aria-hidden="true" />
  </h1>
  <button onClick={() => setPrivacy(true)} aria-label="Confidentialité des Grins" className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full hover:bg-secondary">
    <SlidersHorizontal className="h-5 w-5" />
  </button>
</header>


      <button onClick={() => (mineIdx >= 0 ? setOpen(mineIdx) : setComposing(true))}
        className="mb-6 flex w-full items-center gap-4 rounded-3xl bg-card p-4 text-left shadow-soft transition-transform active:scale-[0.99]">
        <span className="relative shrink-0">
          <span className={`block rounded-full p-[3px] ${mineIdx >= 0 ? "bg-[conic-gradient(var(--primary),var(--success),var(--primary))]" : "bg-border"}`}>
            <span className="block rounded-full bg-background p-[2px]"><UserAvatar name={myProfile?.display_name ?? "Moi"} url={myProfile?.avatar_url} size={56} /></span>
          </span>
          <span onClick={(e) => { e.stopPropagation(); setComposing(true); }} role="button" aria-label="Publier un Grin"
            className="absolute -bottom-0.5 -right-0.5 flex h-6 w-6 items-center justify-center rounded-full border-2 border-background bg-primary text-primary-foreground">
            <Plus className="h-3.5 w-3.5" strokeWidth={3} />
          </span>
        </span>
        <span className="min-w-0 flex-1">
          <span className="block truncate font-semibold">Mon Grin</span>
          <span className="block truncate text-sm text-muted-foreground">
            {mineIdx >= 0 ? `${all[mineIdx]!.grins.length} publication${all[mineIdx]!.grins.length > 1 ? "s" : ""} · ${timeAgo(all[mineIdx]!.grins.at(-1)!.created_at)}` : "Partager un moment"}
          </span>
        </span>
      </button>

      {groups === null && <p className="py-10 text-center text-muted-foreground">Chargement…</p>}
      {groups !== null && others.length === 0 && (
        <p className="py-10 text-center text-muted-foreground">Aucun Grin de vos contacts pour le moment.</p>
      )}
      {fresh.length > 0 && <Section title="Nouveaux" items={fresh} onOpen={setOpen} />}
      {seen.length > 0 && <Section title="Déjà vus" items={seen} onOpen={setOpen} />}

      {open !== null && all[open] && <GrinViewer me={me} groups={all} start={open} onClose={() => { setOpen(null); load(); }} onChanged={load} />}
      {composing && <GrinComposer me={me} onClose={() => setComposing(false)} onPublished={() => { setComposing(false); load(); }} />}
      {privacy && <GrinPrivacy me={me} onClose={() => setPrivacy(false)} />}
      <BottomNav />
    </main>
  );
}

function Section({ title, items, onOpen }: { title: string; items: { g: GrinGroup; i: number }[]; onOpen: (i: number) => void }) {
  return (
    <section className="mb-6">
      <h2 className="mb-3 text-sm font-semibold text-muted-foreground">{title}</h2>
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
        {items.map(({ g, i }) => <Card key={g.author.id} g={g} onClick={() => onOpen(i)} />)}
      </div>
    </section>
  );
}

function Card({ g, onClick }: { g: GrinGroup; onClick: () => void }) {
  const last = g.grins.at(-1)!;
  const url = useGrinMedia(last.kind === "image" ? last.media_path : null);
  return (
    <button onClick={onClick} className="relative aspect-[3/4] overflow-hidden rounded-3xl bg-secondary text-left shadow-soft transition-transform animate-in fade-in zoom-in-95 active:scale-[0.97]"
      style={last.kind === "text" ? { background: last.bg } : undefined}>
      {url && <img src={url} alt="" className="absolute inset-0 h-full w-full object-contain" />}
      {last.kind === "text" && (
        <p className="absolute inset-0 flex items-center justify-center p-4 text-center font-display text-base font-bold line-clamp-5" style={{ color: last.text_color }}>{last.body}</p>
      )}
      {last.kind === "video" && <span className="absolute inset-0 flex items-center justify-center text-4xl">🎥</span>}
      <span className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-foreground/75 to-transparent p-3 pt-10 text-background">
        <span className="block truncate text-sm font-semibold">{g.author.display_name}</span>
        <span className="block text-xs opacity-80">{timeAgo(last.created_at)}{g.grins.length > 1 ? ` · ${g.grins.length}` : ""}</span>
      </span>
      <span className={`absolute left-3 top-3 block rounded-full p-[2px] ${g.unseen ? "bg-[conic-gradient(var(--primary),var(--success),var(--primary))]" : "bg-background/60"}`}>
        <span className="block rounded-full bg-background p-[1.5px]"><UserAvatar name={g.author.display_name} url={g.author.avatar_url} size={34} /></span>
      </span>
    </button>
  );
}
