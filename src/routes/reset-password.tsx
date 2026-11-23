import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useState, type FormEvent } from "react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export const Route = createFileRoute("/reset-password")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
      { title: "Nouveau mot de passe — O'Grin" },
      { name: "description", content: "Choisissez un nouveau mot de passe O'Grin." },
      { property: "og:title", content: "Nouveau mot de passe — O'Grin" },
      { property: "og:description", content: "Choisissez un nouveau mot de passe O'Grin." },
    ],
  }),
  component: ResetPage,
});

function ResetPage() {
  const [password, setPassword] = useState("");
  const navigate = useNavigate();
  async function submit(e: FormEvent) {
    e.preventDefault();
    const { error } = await supabase.auth.updateUser({ password });
    if (error) { toast.error(error.message); return; }
    toast.success("Mot de passe modifié");
    navigate({ to: "/chats", replace: true });
  }
  return (
    <main className="mx-auto flex min-h-dvh max-w-sm flex-col justify-center px-6">
      <h1 className="mb-8 text-center text-3xl font-bold">Nouveau mot de passe</h1>
      <form onSubmit={submit} className="space-y-3">
        <Input aria-label="Nouveau mot de passe" type="password" minLength={8} required value={password} onChange={(e) => setPassword(e.target.value)} className="h-12 rounded-xl" />
        <Button type="submit" className="h-12 w-full rounded-xl">Enregistrer</Button>
      </form>
    </main>
  );
}
