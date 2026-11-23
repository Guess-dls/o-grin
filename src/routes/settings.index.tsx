import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { Search, ShieldCheck } from "lucide-react";
import { RequireAuth } from "@/lib/auth";
import { supabase } from "@/integrations/supabase/client";
import { UserAvatar } from "@/components/Avatar";
import { Input } from "@/components/ui/input";
import { SettingsShell, Section, Nav } from "@/components/settings/ui";
import { searchSections } from "@/components/settings/catalog";
import { InstallAppButton } from "@/components/PwaExperience";
export const Route = createFileRoute("/settings/")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { title: "Paramètres — O'Grin" },
      { name: "description", content: "Votre compte et vos préférences O'Grin." },
      { property: "og:title", content: "Paramètres — O'Grin" },
      { property: "og:description", content: "Votre compte et vos préférences O'Grin." },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
    ],
  }),
  component: () => <RequireAuth>{(s) => <Home me={s.user.id} />}</RequireAuth>,
});
function Home({ me }: { me: string }) {
  const [q, setQ] = useState("");
  const [p, setP] = useState<{
    display_name: string;
    username: string;
    avatar_url: string | null;
  } | null>(null);
  useEffect(() => {
    supabase
      .from("profiles")
      .select("display_name,username,avatar_url")
      .eq("id", me)
      .maybeSingle()
      .then(({ data }) => setP(data));
  }, [me]);
  const shown = searchSections(q);
  return (
    <SettingsShell title="Paramètres" back={false}>
      <div className="flex items-center gap-4 px-2 py-3">
        <UserAvatar name={p?.display_name ?? "Moi"} url={p?.avatar_url} size={70} />
        <div className="min-w-0">
          <h2 className="truncate text-xl font-bold">{p?.display_name ?? "Mon compte"}</h2>
          <p className="text-sm text-muted-foreground">@{p?.username ?? "…"}</p>
          <span className="mt-1 flex items-center gap-1 text-xs text-primary">
            <ShieldCheck className="h-3.5 w-3.5" />
            O'Grin
          </span>
        </div>
      </div>
      <div className="relative">
        <Search className="absolute left-4 top-3.5 h-4 w-4 text-muted-foreground" />
        <Input
          aria-label="Rechercher un paramètre"
          placeholder="Rechercher un paramètre"
          value={q}
          onChange={(e) => setQ(e.target.value)}
          className="h-11 rounded-full border-0 bg-secondary pl-11"
        />
      </div>
      <Section>
        {shown.map((s) => (
          <Nav
            key={s.id}
            icon={s.icon}
            label={s.label}
            hint={s.hint}
            to={s.id}
            danger={s.id === "logout"}
          />
        ))}
      </Section>
      <InstallAppButton className="h-12 w-full justify-start rounded-xl" />
      {!shown.length && (
        <p className="py-8 text-center text-muted-foreground">Aucun paramètre trouvé</p>
      )}
    </SettingsShell>
  );
}
