import { useEffect, useState, type FormEvent } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useServerFn } from "@tanstack/react-start";
import { Camera, KeyRound, LogOut, Mail, Trash2 } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { UserAvatar } from "@/components/Avatar";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { accountDetailsSchema, profileSchema } from "@/lib/settings-schema";
import { deleteMyAccount } from "@/lib/account.functions";
import { disconnectOneSignal } from "@/lib/onesignal";
import { Section, Item, Unavailable } from "./ui";

export function ProfileSettings({ me }: { me: string }) {
  const [p, setP] = useState({ display_name: "", username: "", avatar_url: null as string | null });
  const [d, setD] = useState({ first_name: "", last_name: "", phone: "", bio: "" });
  const [busy, setBusy] = useState(false);
  const [loaded, setLoaded] = useState(false);
  useEffect(() => {
    Promise.all([
      supabase.from("profiles").select("display_name,username,avatar_url").eq("id", me).single(),
      supabase
        .from("account_details")
        .select("first_name,last_name,phone,bio")
        .eq("user_id", me)
        .maybeSingle(),
    ]).then(([a, b]) => {
      if (a.error || b.error) toast.error("Profil indisponible");
      if (a.data) setP(a.data);
      if (b.data) setD(b.data);
      setLoaded(true);
    });
  }, [me]);
  async function save(e: FormEvent) {
    e.preventDefault();
    const a = profileSchema.safeParse(p),
      b = accountDetailsSchema.safeParse(d);
    if (!a.success || !b.success) {
      toast.error(
        !a.success
          ? a.error.issues[0]?.message
          : b.success
            ? "Données invalides"
            : b.error.issues[0]?.message,
      );
      return;
    }
    setBusy(true);
    const r = await supabase.from("profiles").update(a.data).eq("id", me);
    if (!r.error) {
      const res = await supabase.from("account_details").upsert({ user_id: me, ...b.data });
      if (res.error) toast.error("Informations personnelles non enregistrées");
      else toast.success("Profil enregistré");
    } else
      toast.error(r.error.code === "23505" ? "Identifiant déjà pris" : "Enregistrement impossible");
    setBusy(false);
  }
  async function upload(file: File) {
    if (!file.type.startsWith("image/") || file.size > 5 * 1024 * 1024) {
      toast.error("Choisissez une image de moins de 5 Mo");
      return;
    }
    setBusy(true);
    const path = `${me}/${crypto.randomUUID()}`;
    const { error } = await supabase.storage.from("avatars").upload(path, file);
    if (!error) {
      const r = await supabase.from("profiles").update({ avatar_url: path }).eq("id", me);
      if (!r.error) {
        setP((v) => ({ ...v, avatar_url: path }));
        toast.success("Photo modifiée");
      } else toast.error("Photo non enregistrée");
    } else toast.error("Envoi impossible");
    setBusy(false);
  }
  if (!loaded) return <p role="status">Chargement…</p>;
  return (
    <>
      <div className="flex flex-col items-center gap-3 py-2">
        <UserAvatar name={p.display_name} url={p.avatar_url} size={96} />
        <label className="cursor-pointer text-sm font-semibold text-primary">
          <span className="flex items-center gap-2">
            <Camera className="h-4 w-4" />
            Modifier la photo
          </span>
          <input
            aria-label="Photo de profil"
            type="file"
            accept="image/*"
            hidden
            disabled={busy}
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void upload(f);
            }}
          />
        </label>
      </div>
      <form onSubmit={save} className="space-y-4">
        <Section>
          <div className="space-y-4 p-5">
            {(
              [
                ["display_name", "Nom affiché"],
                ["username", "Nom d’utilisateur"],
              ] as const
            ).map(([k, l]) => (
              <label key={k} className="block text-sm font-medium">
                {l}
                <Input
                  value={p[k]}
                  onChange={(e) => setP((v) => ({ ...v, [k]: e.target.value }))}
                  className="mt-1.5 h-11"
                  required
                />
              </label>
            ))}
            {(
              [
                ["first_name", "Prénom"],
                ["last_name", "Nom"],
                ["phone", "Téléphone"],
                ["bio", "Biographie"],
              ] as const
            ).map(([k, l]) => (
              <label key={k} className="block text-sm font-medium">
                {l}
                <Input
                  value={d[k]}
                  onChange={(e) => setD((v) => ({ ...v, [k]: e.target.value }))}
                  className="mt-1.5 h-11"
                  maxLength={k === "bio" ? 200 : 50}
                />
              </label>
            ))}
          </div>
        </Section>
        <Button className="h-12 w-full rounded-xl" disabled={busy}>
          Enregistrer
        </Button>
      </form>
    </>
  );
}
export function AccountSettings() {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [step, setStep] = useState(0);
  const [confirmation, setConfirmation] = useState("");
  const del = useServerFn(deleteMyAccount);
  const navigate = useNavigate();
  useEffect(() => {
    supabase.auth.getUser().then(({ data }) => setEmail(data.user?.email ?? ""));
  }, []);
  async function change(e: FormEvent) {
    e.preventDefault();
    if (!confirm("Confirmer la modification des informations de connexion ?")) return;
    setBusy(true);
    const { error } = await supabase.auth.updateUser({ email, ...(password ? { password } : {}) });
    setBusy(false);
    if (error)
      toast.error("Modification impossible. Vérifiez vos informations ou reconnectez-vous.");
    else {
      toast.success("Modification envoyée. Confirmez le nouvel e-mail si demandé.");
      setPassword("");
    }
  }
  async function remove() {
    setBusy(true);
    try {
      await disconnectOneSignal();
      const r = await del({ data: { confirmation: "SUPPRIMER", acknowledged: true } });
      if (!r.ok) throw new Error();
      await supabase.auth.signOut({ scope: "local" });
      navigate({ to: "/auth" });
    } catch {
      toast.error("Suppression impossible. Le compte a été conservé.");
    }
    setBusy(false);
  }
  return (
    <>
      <form onSubmit={change}>
        <Section>
          <div className="space-y-4 p-5">
            <label className="block text-sm font-medium">
              Adresse e-mail
              <Input
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="mt-2 h-11"
              />
            </label>
            <label className="block text-sm font-medium">
              Nouveau mot de passe
              <Input
                type="password"
                autoComplete="new-password"
                minLength={8}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="mt-2 h-11"
              />
            </label>
            <Button disabled={busy} className="w-full">
              <KeyRound />
              Enregistrer
            </Button>
          </div>
        </Section>
      </form>
      <Section>
        <Unavailable
          icon={Mail}
          label="Désactivation temporaire"
          reason="Suspension réversible et réactivation sécurisée à développer."
        />
      </Section>
      <Section title="Zone sensible">
        <Item icon={Trash2} label="Supprimer mon compte" hint="Cette action est irréversible." />
        <div className="space-y-3 px-5 pb-5">
          {step === 0 ? (
            <Button variant="destructive" onClick={() => setStep(1)}>
              Supprimer le compte
            </Button>
          ) : (
            <>
              <p className="text-sm text-muted-foreground">
                Votre profil, vos messages envoyés et vos Grins seront supprimés. Les copies déjà
                téléchargées par vos contacts ne peuvent pas être effacées. Les fichiers stockés
                peuvent subsister jusqu’au nettoyage du stockage.
              </p>
              {step === 1 ? (
                <Button variant="destructive" onClick={() => setStep(2)}>
                  Je comprends, continuer
                </Button>
              ) : (
                <>
                  <label className="block text-sm">
                    Saisissez SUPPRIMER
                    <Input
                      value={confirmation}
                      onChange={(e) => setConfirmation(e.target.value)}
                      className="mt-2"
                    />
                  </label>
                  <Button
                    variant="destructive"
                    disabled={confirmation !== "SUPPRIMER" || busy}
                    onClick={remove}
                  >
                    Confirmer la suppression définitive
                  </Button>
                </>
              )}
              <Button
                variant="ghost"
                onClick={() => {
                  setStep(0);
                  setConfirmation("");
                }}
              >
                Annuler
              </Button>
            </>
          )}
        </div>
      </Section>
    </>
  );
}
export function LogoutSettings() {
  const navigate = useNavigate();
  const [busy, setBusy] = useState(false);
  async function logout(scope: "local" | "global") {
    if (
      !confirm(
        scope === "global"
          ? "Déconnecter tous vos appareils ? Les accès en cours peuvent rester valides jusqu’à expiration de leur session."
          : "Vous déconnecter de cet appareil ?",
      )
    )
      return;
    setBusy(true);
    let error: Error | null = null;
    try {
      await disconnectOneSignal();
      const result = await supabase.auth.signOut({ scope });
      error = result.error;
    } catch {
      error = new Error("OneSignal device cleanup failed");
    }
    setBusy(false);
    if (error) toast.error("Déconnexion impossible");
    else navigate({ to: "/auth", replace: true });
  }
  return (
    <Section>
      <Item icon={LogOut} label="Déconnexion" />
      <div className="space-y-3 p-5">
        <Button
          variant="outline"
          className="w-full"
          disabled={busy}
          onClick={() => logout("local")}
        >
          Cet appareil
        </Button>
        <Button
          variant="destructive"
          className="w-full"
          disabled={busy}
          onClick={() => logout("global")}
        >
          Tous les appareils
        </Button>
      </div>
    </Section>
  );
}
