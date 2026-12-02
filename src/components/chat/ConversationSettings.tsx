import { useEffect, useState } from "react";
import { ArrowLeft, CircleCheck, CircleOff, Ban, ChevronRight, Eraser, FileText, Flag, Image as ImageIcon, Info, Languages, Link2, Lock, Search, X, Globe, MessageSquare, RotateCcw } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { UserAvatar } from "@/components/Avatar";
import { Switch } from "@/components/ui/switch";
import { LANGUAGES, type TranslateSettings } from "@/lib/translate-settings";
import { useSignedUrl } from "./attachments";
import { useNavigate } from "@tanstack/react-router";
import { markNotificationUnread } from "@/lib/notifications";
import { Button } from "@/components/ui/button";

type Profile = { id: string; username: string; display_name: string; avatar_url: string | null };
type MediaMsg = { id: string; body: string; created_at: string; attachment_path: string | null; attachment_kind: string | null; attachment_name: string | null; view_once: boolean; deleted_at?: string | null | undefined };
type View = "home" | "info" | "media" | "lang" | "report";

const REASONS = ["Spam", "Harcèlement", "Contenu inapproprié", "Arnaque", "Usurpation d'identité", "Autre"];
const URL_RE = /https?:\/\/[^\s]+/g;

export function ConversationSettings(props: {
  me: string; convId: string; other: Profile | null; msgs: MediaMsg[]; locked: boolean;
  blockedByMe: boolean; tr: TranslateSettings; trCustom: boolean;
  onTr: (p: Partial<TranslateSettings>) => void; onTrReset: () => void;
  onSearch: () => void; onLock: () => void; onBlockChange: (b: boolean) => void; onCleared: (ids: string[]) => void; onClose: () => void;
}) {
  const { me, convId, other, msgs, locked, blockedByMe, tr } = props;
  const navigate = useNavigate();
  const [markingUnread, setMarkingUnread] = useState(false);
  const markUnread = async () => {
    setMarkingUnread(true);
    try {
      await markNotificationUnread(convId);
      props.onClose();
      await navigate({ to: "/chats" });
    } catch (error) { toast.error(error instanceof Error ? error.message : "Action impossible"); }
    finally { setMarkingUnread(false); }
  };
  const [view, setView] = useState<View>("home");
  const [since, setSince] = useState<string | null>(null);
  useEffect(() => {
    if (!other) return;
    supabase.from("profiles").select("created_at").eq("id", other.id).maybeSingle().then(({ data }) => setSince(data?.created_at ?? null));
  }, [other]);

  const live = msgs.filter((m) => !m.deleted_at);
  const media = live.filter((m) => m.attachment_path && !m.view_once && (m.attachment_kind === "image" || m.attachment_kind === "video"));
  const docs = live.filter((m) => m.attachment_path && !m.view_once && (m.attachment_kind === "file" || m.attachment_kind === "audio"));
  const links = live.flatMap((m) => (m.body.match(URL_RE) ?? []).map((u) => ({ u, at: m.created_at, id: m.id })));

  const toggleBlock = async () => {
    if (!other) return;
    if (blockedByMe) {
      const { error } = await supabase.from("user_blocks").delete().eq("blocker_id", me).eq("blocked_id", other.id);
      if (error) return void toast.error("Action impossible");
      toast.success(`${other.display_name} est débloqué`);
      props.onBlockChange(false);
    } else {
      if (!confirm(`Bloquer ${other.display_name} ? Vous ne pourrez plus vous écrire.`)) return;
      const { error } = await supabase.from("user_blocks").insert({ blocker_id: me, blocked_id: other.id });
      if (error) return void toast.error("Action impossible");
      toast.success(`${other.display_name} est bloqué`);
      props.onBlockChange(true);
    }
  };

  const clearForMe = async () => {
    const ids = msgs.filter((m) => m.id).map((m) => m.id);
    if (!ids.length || !confirm("Effacer tous les messages de cette discussion pour vous uniquement ?")) return;
    const res = await Promise.all(ids.map((id) => supabase.rpc("hide_message_for_me", { _msg: id })));
    if (res.some((r) => r.error)) toast.error("Certains messages n'ont pas pu être effacés");
    else toast.success("Discussion effacée pour vous");
    props.onCleared(ids);
    props.onClose();
  };

  const title = { home: "Paramètres", info: "Infos", media: "Médias et liens", lang: "Langue d'échange", report: "Signaler" }[view];

  return (
    <div className="fixed inset-0 z-40 flex items-end bg-foreground/40 animate-in fade-in sm:items-center" onClick={props.onClose}>
      <div className="mx-auto flex max-h-[90dvh] w-full max-w-md flex-col rounded-t-3xl bg-card pb-[max(1rem,env(safe-area-inset-bottom))] animate-in slide-in-from-bottom-8 duration-300 sm:rounded-3xl" onClick={(e) => e.stopPropagation()}>
        <div className="flex items-center gap-2 px-4 pt-4">
          {view !== "home" && <button onClick={() => setView("home")} aria-label="Retour" className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-secondary"><ArrowLeft className="h-5 w-5" /></button>}
          <h2 className="flex-1 text-lg font-bold">{title}</h2>
          <button onClick={props.onClose} aria-label="Fermer" className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-secondary"><X className="h-5 w-5" /></button>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto px-4 pb-2">
          {view === "home" && (
            <div className="animate-in fade-in">
              <div className="flex flex-col items-center py-4">
                <UserAvatar name={other?.display_name ?? "?"} url={other?.avatar_url} size={84} />
                <p className="mt-3 text-xl font-bold">{other?.display_name}</p>
                <p className="text-sm text-muted-foreground">@{other?.username}</p>
              </div>
              <div className="mb-4 grid grid-cols-3 gap-2">
                <Quick icon={Search} label="Rechercher" onClick={() => { props.onSearch(); props.onClose(); }} />
                <Quick icon={ImageIcon} label="Médias" onClick={() => setView("media")} />
                <Quick icon={Languages} label="Langue" onClick={() => setView("lang")} />
              </div>
              <Group>
                <Row icon={Info} label="Infos" onClick={() => setView("info")} />
                <Row icon={ImageIcon} label="Médias et liens" value={String(media.length + docs.length + links.length)} onClick={() => setView("media")} />
                <Row icon={Languages} label="Langue d'échange" value={tr.on ? `${code(tr.lang)} ⇄ ${code(tr.out)}` : <Off />} onClick={() => setView("lang")} />
                <Row icon={Lock} label="Verrouillage des messages" value={locked ? <On /> : <Off />} onClick={() => { props.onClose(); props.onLock(); }} />
              </Group>
              <Group>
                <Button variant="ghost" disabled={markingUnread} onClick={() => void markUnread()} className="h-auto w-full justify-start gap-3 rounded-none px-4 py-3.5 font-medium">
                  <MessageSquare className="h-5 w-5 shrink-0" />Marquer comme non lu
                </Button>
                <Row icon={Eraser} label="Effacer la discussion pour moi" onClick={clearForMe} />
              </Group>
              <Group>
                <Row icon={Ban} danger label={blockedByMe ? `Débloquer ${other?.display_name ?? ""}` : `Bloquer ${other?.display_name ?? ""}`} onClick={toggleBlock} />
                <Row icon={Flag} danger label="Signaler" onClick={() => setView("report")} />
              </Group>
            </div>
          )}

          {view === "info" && (
            <div className="space-y-3 py-2 animate-in fade-in">
              <Field label="Nom" value={other?.display_name ?? ""} />
              <Field label="Identifiant" value={`@${other?.username ?? ""}`} />
              {since && <Field label="Sur l'application depuis" value={new Date(since).toLocaleDateString("fr-FR", { month: "long", year: "numeric" })} />}
              <Field label="Messages dans cette discussion" value={String(live.filter((m) => m.body || m.attachment_path).length)} />
              
            </div>
          )}

          {view === "media" && <MediaView media={media} docs={docs} links={links} />}

          {view === "lang" && (
            <div className="space-y-4 py-2 animate-in fade-in">
              <div className="flex items-center justify-between gap-3 rounded-2xl bg-secondary p-4">
                <span className="font-semibold">Traduire cette discussion</span>
                <Switch checked={tr.on} onCheckedChange={(on) => props.onTr({ on })} aria-label="Traduction pour cette discussion" />
              </div>
              <LangSelect label="Messages reçus en" value={tr.lang} onChange={(lang) => props.onTr({ lang })} />
              <LangSelect label="Mes envois traduits en" value={tr.out} onChange={(out) => props.onTr({ out })} />
              <div className="flex items-center gap-2 text-xs text-muted-foreground" title={props.trCustom ? "Réglage propre à cette discussion" : "Réglage général"}>
                {props.trCustom ? <MessageSquare className="h-4 w-4 text-primary" aria-label="Réglage de cette discussion" /> : <Globe className="h-4 w-4" aria-label="Réglage général" />}
                <span className={`h-2 w-2 rounded-full ${props.trCustom ? "bg-primary" : "bg-muted-foreground/40"}`} />
              </div>
              {props.trCustom && <button onClick={props.onTrReset} aria-label="Revenir au réglage général" title="Revenir au réglage général" className="grid h-9 w-9 place-items-center rounded-full bg-secondary text-primary"><RotateCcw className="h-4 w-4" /></button>}
            </div>
          )}

          {view === "report" && other && <ReportView me={me} convId={convId} other={other} blockedByMe={blockedByMe} onDone={async (alsoBlock) => {
            if (alsoBlock && !blockedByMe) {
              await supabase.from("user_blocks").insert({ blocker_id: me, blocked_id: other.id });
              props.onBlockChange(true);
            }
            props.onClose();
          }} />}
        </div>
      </div>
    </div>
  );
}

const code = (c: string) => c.toUpperCase();
const On = () => <CircleCheck aria-label="Activé" className="h-5 w-5 text-primary" />;
const Off = () => <CircleOff aria-label="Désactivé" className="h-5 w-5 text-muted-foreground" />;

function Quick({ icon: Icon, label, onClick }: { icon: typeof Search; label: string; onClick: () => void }) {
  return (
    <button onClick={onClick} aria-label={label} title={label} className="flex h-12 items-center justify-center rounded-2xl bg-secondary transition-transform active:scale-95">
      <Icon className="h-5 w-5 text-primary" />
    </button>
  );
}
function Group({ children }: { children: React.ReactNode }) {
  return <div className="mb-3 overflow-hidden rounded-2xl bg-secondary/60">{children}</div>;
}
function Row({ icon: Icon, label, value, onClick, danger }: { icon: typeof Search; label: string; value?: React.ReactNode; onClick: () => void; danger?: boolean }) {
  return (
    <button onClick={onClick} className={`flex w-full items-center gap-3 px-4 py-3.5 text-left transition-colors hover:bg-secondary ${danger ? "text-destructive" : ""}`}>
      <Icon className="h-5 w-5 shrink-0" />
      <span className="flex-1 truncate font-medium">{label}</span>
      {value && <span className="text-sm text-muted-foreground">{value}</span>}
      {!danger && <ChevronRight className="h-4 w-4 text-muted-foreground" />}
    </button>
  );
}
function Field({ label, value }: { label: string; value: string }) {
  return <div className="rounded-2xl bg-secondary/60 px-4 py-3"><div className="text-xs text-muted-foreground">{label}</div><div className="font-semibold">{value}</div></div>;
}
function LangSelect({ label, value, onChange }: { label: string; value: string; onChange: (v: string) => void }) {
  return (
    <label className="flex items-center justify-between gap-3 text-sm">
      {label}
      <select value={value} onChange={(e) => onChange(e.target.value)} className="h-10 rounded-xl bg-secondary px-3 outline-none focus:ring-2 focus:ring-ring">
        {LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
      </select>
    </label>
  );
}

function MediaView({ media, docs, links }: { media: MediaMsg[]; docs: MediaMsg[]; links: { u: string; at: string; id: string }[] }) {
  const [tab, setTab] = useState<"media" | "docs" | "links">("media");
  return (
    <div className="animate-in fade-in">
      <div className="mb-3 flex gap-1 rounded-full bg-secondary p-1">
        {([["media", `Médias (${media.length})`], ["docs", `Docs (${docs.length})`], ["links", `Liens (${links.length})`]] as const).map(([k, l]) => (
          <button key={k} onClick={() => setTab(k)} className={`flex-1 rounded-full py-1.5 text-sm font-semibold transition-colors ${tab === k ? "bg-card shadow-soft" : "text-muted-foreground"}`}>{l}</button>
        ))}
      </div>
      {tab === "media" && (media.length ? <div className="grid grid-cols-3 gap-1.5">{media.map((m) => <Thumb key={m.id} m={m} />)}</div> : <Empty />)}
      {tab === "docs" && (docs.length ? docs.map((m) => <DocRow key={m.id} m={m} />) : <Empty />)}
      {tab === "links" && (links.length ? links.map((l, i) => (
        <a key={l.id + i} href={l.u} target="_blank" rel="noreferrer" className="flex items-center gap-3 rounded-xl px-2 py-2.5 hover:bg-secondary">
          <Link2 className="h-5 w-5 shrink-0 text-primary" />
          <span className="min-w-0 flex-1 truncate text-sm">{l.u}</span>
        </a>
      )) : <Empty />)}
    </div>
  );
}
function Empty() { return <p className="py-8 text-center text-sm text-muted-foreground">Rien pour l'instant</p>; }
function Thumb({ m }: { m: MediaMsg }) {
  const { url } = useSignedUrl(m.attachment_path);
  return (
    <a href={url ?? undefined} target="_blank" rel="noreferrer" className="relative block aspect-square overflow-hidden rounded-xl bg-secondary">
      {url && m.attachment_kind === "image" && <img src={url} alt="" className="h-full w-full object-cover" loading="lazy" />}
      {url && m.attachment_kind === "video" && <video src={url} preload="metadata" muted className="h-full w-full object-cover" />}
    </a>
  );
}
function DocRow({ m }: { m: MediaMsg }) {
  const { url } = useSignedUrl(m.attachment_path);
  return (
    <a href={url ?? undefined} target="_blank" rel="noreferrer" download={m.attachment_name ?? undefined} className="flex items-center gap-3 rounded-xl px-2 py-2.5 hover:bg-secondary">
      <FileText className="h-5 w-5 shrink-0 text-primary" />
      <span className="min-w-0 flex-1 truncate text-sm">{m.attachment_kind === "audio" ? "Message vocal" : m.attachment_name}</span>
      <span className="text-xs text-muted-foreground">{new Date(m.created_at).toLocaleDateString("fr-FR")}</span>
    </a>
  );
}

function ReportView({ me, convId, other, blockedByMe, onDone }: { me: string; convId: string; other: Profile; blockedByMe: boolean; onDone: (alsoBlock: boolean) => void }) {
  const [reason, setReason] = useState<string | null>(null);
  const [details, setDetails] = useState("");
  const [block, setBlock] = useState(!blockedByMe);
  const [busy, setBusy] = useState(false);
  const submit = async () => {
    if (!reason) return;
    setBusy(true);
    const { error } = await supabase.from("user_reports").insert({ reporter_id: me, reported_id: other.id, conversation_id: convId, reason, details: details.trim().slice(0, 1000) });
    setBusy(false);
    if (error) return void toast.error("Signalement impossible");
    toast.success("Merci, votre signalement a été envoyé");
    onDone(block);
  };
  return (
    <div className="space-y-3 py-2 animate-in fade-in">
      <p className="text-sm text-muted-foreground">Pourquoi signalez-vous {other.display_name} ?</p>
      <div className="flex flex-wrap gap-2">
        {REASONS.map((r) => (
          <button key={r} onClick={() => setReason(r)} className={`rounded-full border px-3 py-1.5 text-sm font-medium transition-colors ${reason === r ? "border-primary bg-primary text-primary-foreground" : "border-border"}`}>{r}</button>
        ))}
      </div>
      <textarea value={details} onChange={(e) => setDetails(e.target.value)} rows={3} placeholder="Détails (facultatif)" className="w-full resize-none rounded-2xl bg-secondary p-3 text-sm outline-none focus:ring-2 focus:ring-ring" />
      {!blockedByMe && (
        <label className="flex items-center justify-between gap-3 text-sm font-medium">
          Bloquer aussi {other.display_name}
          <Switch checked={block} onCheckedChange={setBlock} />
        </label>
      )}
      <button onClick={submit} disabled={!reason || busy} className="h-12 w-full rounded-2xl bg-destructive font-semibold text-destructive-foreground disabled:opacity-50">Envoyer le signalement</button>
    </div>
  );
}
