import { useEffect, useState } from "react";
import {
  Bell,
  Eye,
  EyeOff,
  Shield,
  Timer,
  Ban,
  Smartphone,
  Lock,
  KeyRound,
  Moon,
  Sun,
  Palette,
  MessageCircle,
  Image,
  Type,
  Vibrate,
  Volume2,
  Contrast,
  Accessibility,
  Sparkles,
  Languages,
  Phone,
  Video,
  Mic,
  Camera,
  History,
  HelpCircle,
  UserRound,
  CheckCheck,
  Pin,
  Trash2,
  Edit,
  Download,
  CircleCheck,
  CircleOff,
} from "lucide-react";
import { Link } from "@tanstack/react-router";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { useSettings, playTone } from "@/lib/preferences";
import { useServerFn } from "@tanstack/react-start";
import {
  getPushPublicKey,
  savePushSubscription,
  removePushSubscription,
} from "@/lib/push.functions";
import {
  clearDevicePush,
  messagingRegistration,
  pushAvailability,
  subscribeToPush,
  sendBadgeWorkerMessage,
} from "@/lib/push-registration";
import { getNativePushStatus, isAndroidNativePush, setNativePushEnabled } from "@/lib/onesignal";
import { LANGUAGES } from "@/lib/translate-settings";
import type { Preferences } from "@/lib/settings-schema";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Section, Item, Choice, Toggle, Unavailable } from "./ui";
const visibility = [
  { v: "everyone", l: "Tout le monde" },
  { v: "contacts", l: "Mes contacts" },
  { v: "nobody", l: "Personne" },
] as const;

export function PrivacySettings({ me }: { me: string }) {
  const { prefs: p, update } = useSettings();
  const [blocked, setBlocked] = useState<{ id: string; name: string }[] | null>(null);
  const [factor, setFactor] = useState<{ id: string; status: string }[]>([]);
  const [qr, setQr] = useState("");
  const [secret, setSecret] = useState("");
  const [enrollId, setEnrollId] = useState("");
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    load();
    supabase.auth.mfa.listFactors().then(({ data, error }) => {
      if (error) toast.error("Vérification en deux étapes indisponible");
      else setFactor(data?.totp ?? []);
    });
  }, [me]);
  async function load() {
    const { data, error } = await supabase
      .from("user_blocks")
      .select("blocked_id, profiles!user_blocks_blocked_id_fkey(display_name)")
      .eq("blocker_id", me);
    if (error) toast.error("Liste des blocages indisponible");
    else
      setBlocked(
        (data ?? []).map((b) => ({
          id: b.blocked_id,
          name: b.profiles?.display_name ?? "Utilisateur",
        })),
      );
  }
  async function unblock(id: string) {
    if (!confirm("Débloquer cet utilisateur ?")) return;
    const { error } = await supabase
      .from("user_blocks")
      .delete()
      .eq("blocker_id", me)
      .eq("blocked_id", id);
    if (error) toast.error("Déblocage impossible");
    else {
      toast.success("Utilisateur débloqué");
      load();
    }
  }
  async function enroll() {
    setBusy(true);
    const { data, error } = await supabase.auth.mfa.enroll({
      factorType: "totp",
      friendlyName: "Ogrin",
    });
    setBusy(false);
    if (error) toast.error("Configuration impossible");
    else {
      setQr(data.totp.qr_code);
      setSecret(data.totp.secret);
      setEnrollId(data.id);
    }
  }
  async function verify() {
    setBusy(true);
    const { error } = await supabase.auth.mfa.challengeAndVerify({ factorId: enrollId, code });
    setBusy(false);
    if (error) toast.error("Code invalide ou expiré");
    else {
      setFactor([{ id: enrollId, status: "verified" }]);
      setQr("");
      setSecret("");
      toast.success("Vérification en deux étapes activée");
    }
  }
  return (
    <>
      <Section title="Visibilité">
        <Choice
          icon={Eye}
          label="Photo de profil"
          value={p.avatarVisibility}
          options={[...visibility]}
          onChange={(v) => update({ avatarVisibility: v as Preferences["avatarVisibility"] })}
        />
        <Choice
          icon={UserRound}
          label="Informations personnelles"
          value={p.infoVisibility}
          options={[...visibility]}
          onChange={(v) => update({ infoVisibility: v as Preferences["infoVisibility"] })}
        />
        <Unavailable
          icon={History}
          label="Dernière connexion"
          reason="Non collectée actuellement : aucune dernière connexion n’est publiée."
        />
        <Unavailable
          icon={Eye}
          label="Statut en ligne"
          reason="Présence en ligne non publiée actuellement."
        />
        <Toggle
          icon={CheckCheck}
          label="Confirmations de lecture"
          checked={p.readReceipts}
          onChange={(v) => update({ readReceipts: v })}
        />
      </Section>
      <Section title="Messages">
        <Choice
          icon={Timer}
          label="Durée par défaut de mes nouveaux messages"
          value={p.disappear}
          options={[
            { v: 0, l: "Désactivé" },
            { v: 86400, l: "24 heures" },
            { v: 604800, l: "7 jours" },
            { v: 7776000, l: "90 jours" },
          ]}
          onChange={(v) => update({ disappear: v as Preferences["disappear"] })}
        />
        <p className="p-4 text-xs text-muted-foreground">
          Le minuteur de la discussion est prioritaire. Les messages expirés sont masqués, pas
          encore effacés automatiquement du stockage.
        </p>
      </Section>
      <Section title="Utilisateurs bloqués">
        {blocked === null ? (
          <p className="p-4">Chargement…</p>
        ) : !blocked.length ? (
          <p className="p-4 text-sm text-muted-foreground">Aucun utilisateur bloqué</p>
        ) : (
          blocked.map((b) => (
            <Item key={b.id} icon={Ban} label={b.name}>
              <Button variant="outline" size="sm" onClick={() => unblock(b.id)}>
                Débloquer
              </Button>
            </Item>
          ))
        )}
      </Section>
      <Section title="Sécurité">
        <Item icon={KeyRound} label="Vérification en deux étapes">
          {factor.some((f) => f.status === "verified") ? (
            <CircleCheck className="h-5 w-5 text-success" />
          ) : (
            <Button size="sm" disabled={busy || !!qr} onClick={enroll}>
              Configurer
            </Button>
          )}
        </Item>
        {qr && (
          <div className="space-y-3 p-5">
            <p className="text-sm">
              Ajoutez ce code à votre application d’authentification, puis saisissez le code à six
              chiffres.
            </p>
            <img
              src={
                qr.startsWith("data:") ? qr : `data:image/svg+xml;utf-8,${encodeURIComponent(qr)}`
              }
              alt="Configuration de l’authentification"
              className="mx-auto h-48 w-48"
            />
            <details>
              <summary>Clé de configuration</summary>
              <code className="break-all text-xs">{secret}</code>
            </details>
            <Input
              aria-label="Code de vérification"
              inputMode="numeric"
              maxLength={6}
              value={code}
              onChange={(e) => setCode(e.target.value)}
            />
            <Button disabled={busy || !/^\d{6}$/.test(code)} onClick={verify}>
              Vérifier
            </Button>
          </div>
        )}
        <Unavailable
          icon={Smartphone}
          label="Appareils connectés et sessions actives"
          reason="Inventaire des appareils et révocation individuelle à développer."
        />
        <Unavailable
          icon={Lock}
          label="Verrouillage PIN ou biométrique"
          reason="Stockage sécurisé local et authentification biométrique à intégrer."
        />
        <Item icon={LogOutIcon} label="Déconnexion à distance">
          <Button variant="ghost" asChild>
            <Link to="/settings/$section" params={{ section: "logout" }}>
              Tous les appareils
            </Link>
          </Button>
        </Item>
      </Section>
    </>
  );
}
const LogOutIcon = Smartphone;
export function AppearanceSettings() {
  const { prefs: p, update } = useSettings();
  return (
    <>
      <Section title="Votre thème">
        <Choice
          icon={Sun}
          label="Mode"
          value={p.theme}
          options={[
            { v: "light", l: "Clair" },
            { v: "dark", l: "Sombre" },
            { v: "system", l: "Automatique" },
          ]}
          onChange={(v) => update({ theme: v })}
        />
        <Choice
          icon={Palette}
          label="Couleur d’accent"
          value={p.accent}
          options={[
            { v: "orange", l: "Orange" },
            { v: "rose", l: "Rose" },
            { v: "green", l: "Vert" },
          ]}
          onChange={(v) => update({ accent: v })}
        />
        <Choice
          icon={MessageCircle}
          label="Espacement des messages"
          value={p.bubble}
          options={[
            { v: "soft", l: "Aéré" },
            { v: "compact", l: "Compact" },
          ]}
          onChange={(v) => update({ bubble: v })}
        />
        <Choice
          icon={Image}
          label="Fond des discussions"
          value={p.wallpaper}
          options={[
            { v: "plain", l: "Uni" },
            { v: "peach", l: "Pêche" },
            { v: "dots", l: "Points" },
          ]}
          onChange={(v) => update({ wallpaper: v })}
        />
        <Choice
          icon={Type}
          label="Taille du texte"
          value={p.textSize}
          options={[
            { v: "small", l: "Petite" },
            { v: "normal", l: "Normale" },
            { v: "large", l: "Grande" },
          ]}
          onChange={(v) => update({ textSize: v })}
        />
      </Section>
      <section>
        <h2 className="mb-3 text-xs font-bold uppercase tracking-wide text-muted-foreground">
          Aperçu
        </h2>
        <div
          className={`space-y-3 rounded-3xl border border-border bg-muted/40 p-5 ${p.wallpaper === "plain" ? "" : `wall-${p.wallpaper}`}`}
        >
          <p className="w-fit max-w-[85%] rounded-2xl rounded-bl-md bg-bubble-in px-4 py-3 text-bubble-in-foreground shadow-soft">
            On se retrouve sur O'Grin ?
          </p>
          <p className="ml-auto w-fit max-w-[85%] rounded-2xl rounded-br-md bg-bubble-out px-4 py-3 text-bubble-out-foreground">
            Avec plaisir ! ☀️
          </p>
        </div>
      </section>
    </>
  );
}
export function NotificationsSettings() {
  const { prefs: p, update, userId } = useSettings();
  const [permission, setPermission] = useState("default");
  const [pushEnabled, setPushEnabled] = useState(false);
  const [pushBusy, setPushBusy] = useState(false);
  const [pushReason, setPushReason] = useState<string | null>(null);
  const [nativeAndroid, setNativeAndroid] = useState(false);
  const [platformReady, setPlatformReady] = useState(false);
  const publicKey = useServerFn(getPushPublicKey);
  const saveSubscription = useServerFn(savePushSubscription);
  const removeSubscription = useServerFn(removePushSubscription);
  useEffect(() => {
    let alive = true;
    setPlatformReady(false);
    const isNativeAndroid = isAndroidNativePush();
    setNativeAndroid(isNativeAndroid);
    if (isNativeAndroid) {
      setPushReason(null);
      if (userId) {
        void getNativePushStatus(userId)
          .then((status) => {
            if (!alive) return;
            setPermission(status.permission ? "granted" : "denied");
            setPushEnabled(status.enabled);
          })
          .catch(() => {
            if (alive) toast.error("Notifications natives indisponibles");
          })
          .finally(() => {
            if (alive) setPlatformReady(true);
          });
      } else setPlatformReady(true);
      return () => {
        alive = false;
      };
    }
    setPermission(typeof Notification === "undefined" ? "unsupported" : Notification.permission);
    setPushReason(pushAvailability());
    setPlatformReady(true);
    if ("serviceWorker" in navigator)
      void messagingRegistration()
        .then(async (r) => {
          const enabled = !!(await r?.pushManager.getSubscription());
          if (alive) setPushEnabled(enabled);
        })
        .catch(() => {});
    return () => {
      alive = false;
    };
  }, [userId]);
  async function togglePush(enabled: boolean) {
    setPushBusy(true);
    try {
      if (nativeAndroid) {
        if (!userId) throw new Error("Connectez-vous pour activer les notifications");
        if (enabled) {
          const optedIn = await setNativePushEnabled(userId, true);
          if (!optedIn) throw new Error("Autorisez les notifications dans les paramètres Android");
          if (!p.notifications && !(await update({ notifications: true }))) {
            await setNativePushEnabled(userId, false);
            throw new Error("Préférence non enregistrée");
          }
          setPermission("granted");
          setPushEnabled(true);
          toast.success("Notifications natives activées sur cet appareil");
        } else {
          await setNativePushEnabled(userId, false);
          setPushEnabled(false);
        }
        return;
      }
      if (enabled) {
        const result = await Notification.requestPermission();
        setPermission(result);
        if (result !== "granted")
          throw new Error("Autorisez les notifications dans votre navigateur");
        const subscription = await subscribeToPush(await publicKey());
        try {
          const saved = await saveSubscription({ data: subscription.toJSON() });
          if (!(await sendBadgeWorkerMessage({ type: "BIND_BADGE", userId: saved.userId })))
            throw new Error("Compteur de cet appareil indisponible");
          if (!(await update({ notifications: true })))
            throw new Error("Préférence non enregistrée");
          window.dispatchEvent(new Event("ogrin-notifications-read"));
        } catch (error) {
          await subscription.unsubscribe();
          throw error;
        }
        setPushEnabled(true);
        toast.success("Notifications activées sur cet appareil");
      } else {
        const registration = await messagingRegistration();
        const subscription = await registration?.pushManager.getSubscription();
        if (subscription) await removeSubscription({ data: { endpoint: subscription.endpoint } });
        await clearDevicePush();
        setPushEnabled(false);
      }
    } catch (error) {
      toast.error(
        error instanceof Error ? error.message : "Activation des notifications impossible",
      );
    } finally {
      setPushBusy(false);
    }
  }
  async function toggle(v: boolean) {
    if (v && !nativeAndroid) {
      if (typeof Notification === "undefined") {
        toast.error("Notifications non prises en charge sur cet appareil");
        return;
      }
      const state = await Notification.requestPermission();
      setPermission(state);
      if (state !== "granted") {
        toast.error("Autorisez les notifications dans votre navigateur");
        return;
      }
    }
    update({ notifications: v });
  }
  return (
    <>
      <Section>
        <Toggle
          icon={Bell}
          label="Notifications des messages"
          checked={p.notifications && (nativeAndroid || permission === "granted")}
          onChange={toggle}
        />
        <Toggle
          icon={Smartphone}
          label="Application fermée · cet appareil"
          hint={
            nativeAndroid
              ? pushEnabled
                ? "OneSignal activé sur cet appareil"
                : "Notifications natives désactivées sur cet appareil"
              : (pushReason ??
                (pushEnabled
                  ? "Activées sur cet appareil · compteur synchronisé"
                  : "Désactivées sur cet appareil"))
          }
          checked={pushEnabled}
          disabled={!platformReady || pushBusy || !!pushReason}
          onChange={(v) => void togglePush(v)}
        />
        <p className="px-4 py-2 text-xs text-muted-foreground">
          Sur iPhone/iPad dès iOS 16.4, installez l’application et autorisez les notifications et
          les pastilles. Sur Android, la pastille dépend du lanceur ; le total exact reste dans
          Discussions. L’affichage natif « 99+ » est choisi par votre appareil.
        </p>
        <Toggle
          icon={Volume2}
          label="Sons de notification"
          checked={p.sound}
          onChange={(v) => update({ sound: v })}
        />
        <Choice
          icon={Volume2}
          label="Sonnerie"
          value={p.ringtone}
          options={[
            { v: "soft", l: "Douce" },
            { v: "bright", l: "Claire" },
            { v: "bell", l: "Cloche" },
          ]}
          onChange={(v) => {
            playTone(v);
            update({ ringtone: v });
          }}
        />
        <Toggle
          icon={Vibrate}
          label="Vibrations"
          checked={p.vibration}
          onChange={(v) => {
            if (v && !navigator.vibrate) {
              toast.error("Vibrations non prises en charge");
              return;
            }
            if (v) navigator.vibrate(150);
            update({ vibration: v });
          }}
        />
        <Toggle
          icon={Eye}
          label="Aperçu des messages"
          checked={p.previews}
          onChange={(v) => update({ previews: v })}
        />
        <Toggle
          icon={Moon}
          label="Ne pas déranger"
          checked={p.dnd}
          onChange={(v) => update({ dnd: v })}
        />
        <Unavailable
          icon={MessageCircle}
          label="Notifications des groupes"
          reason="Les discussions de groupe ne sont pas encore disponibles."
        />
        <Unavailable
          icon={Phone}
          label="Notifications des appels audio"
          reason="Service d’appels non connecté."
        />
        <Unavailable
          icon={Video}
          label="Notifications des appels vidéo"
          reason="Service d’appels non connecté."
        />
      </Section>
      <Button asChild variant="outline" className="w-full">
        <Link to="/settings/$section" params={{ section: "storage" }}>
          Notifications par conversation
        </Link>
      </Button>
    </>
  );
}
export function AccessibilitySettings() {
  const { prefs: p, update } = useSettings();
  const [sample, setSample] = useState("Bonjour, bienvenue sur O'Grin.");
  return (
    <>
      <Section>
        <Item icon={Type} label="Taille de police">
          <span className="text-sm font-semibold text-primary">{p.fontSize} px</span>
        </Item>
        <div className="px-5 pb-4">
          <input
            aria-label="Taille de police"
            type="range"
            min={14}
            max={22}
            value={p.fontSize}
            onChange={(e) => update({ fontSize: Number(e.target.value) })}
            className="w-full accent-primary"
          />
        </div>
        <Toggle
          icon={Contrast}
          label="Contraste renforcé"
          checked={p.highContrast}
          onChange={(v) => update({ highContrast: v })}
        />
        <Toggle
          icon={Accessibility}
          label="Réduire les animations"
          checked={p.reducedMotion}
          onChange={(v) => update({ reducedMotion: v })}
        />
        <Item icon={Volume2} label="Lecture vocale">
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              if (!("speechSynthesis" in window)) {
                toast.error("Lecture vocale indisponible");
                return;
              }
              const u = new SpeechSynthesisUtterance(sample);
              u.lang = "fr-FR";
              speechSynthesis.speak(u);
            }}
          >
            Écouter
          </Button>
        </Item>
        <div className="px-5 pb-4">
          <Input
            aria-label="Texte à lire"
            value={sample}
            onChange={(e) => setSample(e.target.value)}
          />
        </div>
        <Unavailable
          icon={Mic}
          label="Sous-titres des messages vocaux"
          reason="Service de transcription à connecter."
        />
      </Section>
    </>
  );
}
export function CallsSettings() {
  const [permissions, setPermissions] = useState({ audio: "Non vérifié", video: "Non vérifié" });
  async function request(kind: "audio" | "video") {
    try {
      if (!navigator.mediaDevices) throw new Error();
      const stream = await navigator.mediaDevices.getUserMedia({ [kind]: true });
      stream.getTracks().forEach((t) => t.stop());
      setPermissions((v) => ({ ...v, [kind]: "Autorisé" }));
    } catch {
      setPermissions((v) => ({ ...v, [kind]: "Refusé ou indisponible" }));
      toast.error("Autorisation non accordée");
    }
  }
  return (
    <>
      <Section>
        <Unavailable
          icon={Phone}
          label="Appels audio"
          reason="Signalisation, réseau TURN et service d’appels à connecter."
        />
        <Unavailable icon={Video} label="Appels vidéo" reason="Service d’appels non connecté." />
        <Item icon={Mic} label="Microphone" hint={permissions.audio}>
          <Button size="sm" variant="outline" onClick={() => request("audio")}>
            Vérifier
          </Button>
        </Item>
        <Item icon={Camera} label="Caméra" hint={permissions.video}>
          <Button size="sm" variant="outline" onClick={() => request("video")}>
            Vérifier
          </Button>
        </Item>
        <Unavailable
          icon={Volume2}
          label="Sonnerie des appels"
          reason="Disponible après connexion du service d’appels."
        />
        <Unavailable
          icon={History}
          label="Historique des appels"
          reason="Aucun appel n’est enregistré actuellement."
        />
        <Unavailable
          icon={Shield}
          label="Confidentialité des appels"
          reason="Disponible après connexion du service d’appels."
        />
      </Section>
    </>
  );
}
export function AdvancedSettings() {
  const { prefs: p, update } = useSettings();
  function tr(patch: Partial<Preferences>) {
    void update(patch);
  }
  return (
    <>
      <Section title="Langues">
        <Toggle
          icon={Languages}
          label="Traduction automatique"
          checked={p.translation}
          onChange={(v) => tr({ translation: v })}
        />
        {(["language", "outgoingLanguage"] as const).map((k) => (
          <Item
            key={k}
            icon={Languages}
            label={k === "language" ? "Messages reçus en" : "Mes envois traduits en"}
          >
            <select
              aria-label={k === "language" ? "Langue reçue" : "Langue envoyée"}
              value={p[k]}
              onChange={(e) => tr({ [k]: e.target.value as Preferences["language"] })}
              className="max-w-32 rounded-lg bg-secondary p-2 text-sm"
            >
              {LANGUAGES.map((l) => (
                <option value={l.code} key={l.code}>
                  {l.label}
                </option>
              ))}
            </select>
          </Item>
        ))}
      </Section>
      <Section title="Discussions">
        <Item
          icon={Trash2}
          label="Suppression des messages"
          hint="Disponible dans le menu de chaque message."
        />
        <Item icon={Sparkles} label="Réactions" hint="Disponible dans le menu de chaque message." />
        <Item
          icon={Lock}
          label="Verrouillage des suppressions"
          hint="Disponible dans les paramètres de chaque discussion."
        />
        <Unavailable
          icon={Edit}
          label="Modification des messages envoyés"
          reason="Historique d’édition et contrôle serveur à développer."
        />
        <Unavailable
          icon={Lock}
          label="Verrouillage individuel par PIN"
          reason="Protection locale sécurisée à intégrer."
        />
        <Unavailable
          icon={UserRound}
          label="Plusieurs comptes simultanés"
          reason="Gestion isolée des sessions à intégrer."
        />
        <Item
          icon={Smartphone}
          label="Synchronisation multi-appareils"
          hint="Messages et préférences synchronisés après connexion."
        />
        <Unavailable
          icon={Smartphone}
          label="Sessions actives"
          reason="Inventaire des appareils à développer."
        />
      </Section>
    </>
  );
}
