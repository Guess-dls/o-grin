import { useState } from "react";
import { CircleHelp, Flag, FileText, Shield, Info, Send } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SETTINGS_VERSION } from "@/lib/settings-schema";
import { Section, Item, Unavailable } from "./ui";
export function HelpSettings({ me }: { me: string }) {
  const [subject, setSubject] = useState("");
  const [details, setDetails] = useState("");
  const [busy, setBusy] = useState(false);
  async function send(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    const { error } = await supabase
      .from("support_requests")
      .insert({ user_id: me, subject: subject.trim(), details: details.trim() });
    setBusy(false);
    if (error) toast.error("Signalement non envoyé");
    else {
      toast.success("Demande enregistrée");
      setSubject("");
      setDetails("");
    }
  }
  return (
    <>
      <Section title="Centre d’aide">
        {[
          {
            q: "Comment bloquer un utilisateur ?",
            a: "Ouvrez la discussion, puis ses paramètres et choisissez Bloquer.",
          },
          {
            q: "Comment supprimer un message ?",
            a: "Ouvrez le menu du message par un appui long. La suppression pour tous est impossible si les messages sont verrouillés.",
          },
          {
            q: "Mes préférences sont-elles synchronisées ?",
            a: "Oui, vos préférences de compte sont enregistrées et chargées sur chaque appareil connecté.",
          },
          {
            q: "Pourquoi certaines options sont-elles indisponibles ?",
            a: "Les appels et certains contrôles de sécurité nécessitent des services supplémentaires. Les notifications application fermée dépendent de votre appareil et de l’autorisation du navigateur.",
          },
        ].map((x) => (
          <details key={x.q} className="p-4">
            <summary className="cursor-pointer font-semibold">{x.q}</summary>
            <p className="mt-2 text-sm text-muted-foreground">{x.a}</p>
          </details>
        ))}
      </Section>
      <Section title="Contacter le support / Signaler un problème">
        <p className="px-5 pt-4 text-xs text-muted-foreground">
          Votre demande sera conservée pour l’équipe O'Grin. Aucun délai de réponse n’est encore
          garanti.
        </p>
        <form onSubmit={send} className="space-y-3 p-5">
          <Input
            aria-label="Sujet"
            placeholder="Sujet"
            minLength={3}
            maxLength={120}
            required
            value={subject}
            onChange={(e) => setSubject(e.target.value)}
          />
          <textarea
            aria-label="Description du problème"
            placeholder="Décrivez votre problème"
            minLength={10}
            maxLength={4000}
            required
            rows={4}
            value={details}
            onChange={(e) => setDetails(e.target.value)}
            className="w-full rounded-lg border border-input bg-background p-3 text-sm"
          />
          <Button
            disabled={busy || subject.trim().length < 3 || details.trim().length < 10}
            className="w-full"
          >
            <Send />
            Envoyer
          </Button>
        </form>
        <Item
          icon={Flag}
          label="Signaler un utilisateur"
          hint="Disponible dans les paramètres de sa discussion."
        />
      </Section>
      <Section title="Informations légales">
        <Unavailable
          icon={FileText}
          label="Conditions générales d’utilisation"
          reason="Document officiel à fournir et à valider avant commercialisation."
        />
        <Unavailable
          icon={Shield}
          label="Politique de confidentialité"
          reason="Document officiel à fournir : responsable, finalités, conservation et droits."
        />
        <Item
          icon={Info}
          label="À propos de O'Grin"
          hint={`Messagerie et Grins du jour · Version ${SETTINGS_VERSION}`}
        />
      </Section>
    </>
  );
}
