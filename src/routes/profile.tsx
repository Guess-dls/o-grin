import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useEffect, useState, type FormEvent } from "react";
import { ArrowLeft, LogOut } from "lucide-react";
import { toast } from "sonner";
import type { Session } from "@supabase/supabase-js";
import { supabase } from "@/integrations/supabase/client";
import { RequireAuth } from "@/lib/auth";
import { disconnectOneSignal } from "@/lib/onesignal";
import { BottomNav } from "@/components/BottomNav";
import { UserAvatar } from "@/components/Avatar";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export const Route = createFileRoute("/profile")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
      { title: "Profil — O'Grin" },
      { name: "description", content: "Votre profil O'Grin." },
      { property: "og:title", content: "Profil — O'Grin" },
      { property: "og:description", content: "Votre profil O'Grin." },
    ],
  }),
  component: () => <RequireAuth>{(s) => <Profile session={s} />}</RequireAuth>,
});

function Profile({ session }: { session: Session }) {
  const me = session.user.id;
  const navigate = useNavigate();
  const [username, setUsername] = useState("");
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    supabase.from("profiles").select("username, display_name").eq("id", me).single().then(({ data }) => {
      if (data) { setUsername(data.username); setName(data.display_name); }
    });
  }, [me]);

  async function save(e: FormEvent) {
    e.preventDefault();
    const u = username.trim().toLowerCase();
    if (!/^[a-z0-9_]{3,20}$/.test(u)) { toast.error("Identifiant : 3 à 20 lettres, chiffres ou _"); return; }
    if (!name.trim()) { toast.error("Nom requis"); return; }
    setBusy(true);
    const { error } = await supabase.from("profiles").update({ username: u, display_name: name.trim().slice(0, 50) }).eq("id", me);
    setBusy(false);
    if (error) { toast.error(error.code === "23505" ? "Identifiant déjà pris" : "Échec de l'enregistrement"); return; }
    toast.success("Profil enregistré");
  }

  async function signOut() {
    if (!confirm("Vous déconnecter de cet appareil ?")) return;
    try {
      await disconnectOneSignal();
      const { error } = await supabase.auth.signOut({ scope: "local" });
      if (error) throw error;
    } catch {
      toast.error("Déconnexion impossible");
      return;
    }
    navigate({ to: "/auth", replace: true });
  }

  return (
    <main className="mx-auto min-h-dvh max-w-2xl px-5 pb-28 pt-4">
      <header className="mb-6 flex items-center gap-2">
        <Link to="/chats" aria-label="Retour" className="flex h-11 w-11 items-center justify-center rounded-full hover:bg-secondary"><ArrowLeft className="h-5 w-5" /></Link>
        <h1 className="text-2xl font-bold">Profil</h1>
      </header>
      <div className="mb-6 flex justify-center"><UserAvatar name={name || "?"} size={96} /></div>
      <form onSubmit={save} className="space-y-4 rounded-3xl bg-card p-5 shadow-soft">
        <label className="block text-sm font-medium">Nom
          <Input value={name} onChange={(e) => setName(e.target.value)} className="mt-1.5 h-12 rounded-xl" />
        </label>
        <label className="block text-sm font-medium">Identifiant
          <Input value={username} onChange={(e) => setUsername(e.target.value)} className="mt-1.5 h-12 rounded-xl" />
        </label>
        <p className="text-sm text-muted-foreground">{session.user.email}</p>
        <Button type="submit" disabled={busy} className="h-12 w-full rounded-xl">Enregistrer</Button>
      </form>
      <Button variant="ghost" onClick={signOut} className="mt-6 h-12 w-full rounded-xl text-destructive">
        <LogOut className="h-4 w-4" /> Se déconnecter
      </Button>
      <BottomNav />
    </main>
  );
}
