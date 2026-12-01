import { createFileRoute, Link } from "@tanstack/react-router";
import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { AlertCircle, ArrowLeft, ArrowLeftRight, Ban, Check, CheckCheck, Clock, Languages, Lock, Timer, TimerOff, MoreVertical, Paperclip, Search, SendHorizontal, X } from "lucide-react";
import { LockSettings, MessageActions } from "@/components/chat/message-lock";
import type { Session } from "@supabase/supabase-js";
import { supabase } from "@/integrations/supabase/client";
import { RequireAuth } from "@/lib/auth";
import { UserAvatar } from "@/components/Avatar";
import { toast } from "sonner";
import { AttachMenu, AttachmentView, kindOf, Mic, ViewOnceTile, VoiceRecorder } from "@/components/chat/attachments";
import { useServerFn } from "@tanstack/react-start";
import { translateText } from "@/lib/translate.functions";
import { langLabel, langName, useChatTranslate } from "@/lib/translate-settings";
import { ConversationSettings } from "@/components/chat/ConversationSettings";
import { useSettings } from "@/lib/preferences";
import { markNotificationRead } from "@/lib/notifications";
import { cacheableMessages, mergeQueuedMessages, pendingTextMessages, readOfflineSnapshot, writeOfflineSnapshot } from "@/lib/offline-store";

export const Route = createFileRoute("/chat/$id")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
      { title: "Discussion — O'Grin" },
      { name: "description", content: "Conversation privée sur O'Grin." },
      { property: "og:title", content: "Discussion — O'Grin" },
      { property: "og:description", content: "Conversation privée sur O'Grin." },
    ],
  }),
  component: () => <RequireAuth>{(s) => <Chat session={s} />}</RequireAuth>,
});

const MAX_BYTES = 50 * 1024 * 1024;
const COLS = "id, client_id, sender_id, body, created_at, attachment_path, attachment_kind, attachment_name, attachment_size, view_once, kind, deleted_at, expires_at";

type Msg = {
  id: string;
  client_id: string;
  sender_id: string;
  body: string;
  created_at: string;
  attachment_path: string | null;
  attachment_kind: string | null;
  attachment_name: string | null;
  attachment_size: number | null;
  view_once: boolean;
  kind?: string;
  deleted_at?: string | null;
  expires_at?: string | null;
  status?: "pending" | "failed";
  file?: File;
  uploaded?: boolean;
  localUrl?: string | undefined;
};
type Profile = { id: string; username: string; display_name: string; avatar_url: string | null };
type ChatSnapshot = {
  messages: Msg[];
  other: Profile | null;
  otherRead: string;
  locked: boolean;
  isAdmin: boolean;
  hidden: string[];
  disappear: number;
  reactions: Record<string, Record<string, string>>;
  views: string[];
};

function Chat({ session }: { session: Session }) {
  const { id } = Route.useParams();
  const me = session.user.id;
  const [msgs, setMsgs] = useState<Msg[]>([]);
  const [views, setViews] = useState<Set<string>>(new Set());
  const [other, setOther] = useState<Profile | null>(null);
  const [otherRead, setOtherRead] = useState("1970-01-01");
  const [text, setText] = useState("");
  const [denied, setDenied] = useState(false);
  const [menu, setMenu] = useState(false);
  const [recording, setRecording] = useState(false);
  const [locked, setLocked] = useState(false);
  const [isAdmin, setIsAdmin] = useState(false);
  const [hidden, setHidden] = useState<Set<string>>(new Set());
  const [lockOpen, setLockOpen] = useState(false);
  const [action, setAction] = useState<Msg | null>(null);
  const [tr, setConvTr, trCustom, resetConvTr] = useChatTranslate(id);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [search, setSearch] = useState<string | null>(null);
  const [disappear, setDisappear] = useState(0);
  const [timerOpen, setTimerOpen] = useState(false);
  const [reactions, setReactions] = useState<Record<string, Record<string, string>>>({});
  const [now, setNow] = useState(Date.now());
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), 15000); return () => clearInterval(t); }, []);
  const applyReaction = (mid: string, uid: string, emoji: string | null) => setReactions((r) => {
    const cur = { ...(r[mid] ?? {}) };
    if (emoji) cur[uid] = emoji; else delete cur[uid];
    return { ...r, [mid]: cur };
  });
  async function react(m: Msg, emoji: string) {
    if (!navigator.onLine) { toast.error("Réaction disponible au retour du réseau"); return; }
    const prev = reactions[m.id]?.[me];
    if (prev === emoji) {
      applyReaction(m.id, me, null);
      const { error } = await supabase.from("message_reactions").delete().eq("message_id", m.id).eq("user_id", me);
      if (error) { applyReaction(m.id, me, prev); toast.error("Réaction impossible"); }
    } else {
      applyReaction(m.id, me, emoji);
      const { error } = await supabase.from("message_reactions").upsert({ message_id: m.id, user_id: me, emoji });
      if (error) { applyReaction(m.id, me, prev ?? null); toast.error("Réaction impossible"); }
    }
  }
  async function chooseDisappear(secs: number) {
    const prev = disappear;
    setDisappear(secs); setTimerOpen(false);
    const { error } = await supabase.rpc("set_disappear", { _conv: id, _secs: secs });
    if (error) { setDisappear(prev); toast.error("Impossible de modifier le minuteur"); }
  }
  const [blocks, setBlocks] = useState({ byMe: false, byOther: false });
  useEffect(() => {
    if (!other) return;
    const load = async () => {
      const { data } = await supabase.from("user_blocks").select("blocker_id, blocked_id")
        .or(`and(blocker_id.eq.${me},blocked_id.eq.${other.id}),and(blocker_id.eq.${other.id},blocked_id.eq.${me})`);
      setBlocks({ byMe: !!data?.some((b) => b.blocker_id === me), byOther: !!data?.some((b) => b.blocker_id === other.id) });
    };
    load();
    const ch = supabase.channel(`blocks-${Math.random().toString(36).slice(2)}`)
      .on("postgres_changes", { event: "*", schema: "public", table: "user_blocks" }, load).subscribe();
    return () => { supabase.removeChannel(ch); };
  }, [other, me]);
  const { prefs } = useSettings();
  const trFn = useServerFn(translateText);
  const bottom = useRef<HTMLDivElement>(null);
  const readyToCache = useRef(false);
  const sending = useRef(new Set<string>());

  const markRead = useCallback(() => {
    if (document.hidden) return;
    void markNotificationRead(id);
    supabase.from("conversation_members").update({ last_read_at: new Date().toISOString() }).eq("conversation_id", id).eq("user_id", me).then();
  }, [id, me]);

  useEffect(() => {
    const visible = () => { if (!document.hidden) markRead(); };
    document.addEventListener("visibilitychange", visible);
    window.addEventListener("focus", visible);
    return () => {
      document.removeEventListener("visibilitychange", visible);
      window.removeEventListener("focus", visible);
    };
  }, [markRead]);

  useEffect(() => {
    let alive = true;
    readyToCache.current = false;
    setDenied(false);
    (async () => {
      const [cached, queued] = await Promise.all([
        readOfflineSnapshot<ChatSnapshot>(me, "chat", id).catch(() => null),
        readOfflineSnapshot<Msg[]>(me, "outbox", id).catch(() => null),
      ]);
      if (!alive) return;
      const pending = (queued ?? []).filter((m) => !m.attachment_path).map((m) => ({ ...m, status: "pending" as const }));
      if (cached) {
        setOther(cached.other);
        setOtherRead(cached.otherRead);
        setLocked(cached.locked);
        setIsAdmin(cached.isAdmin);
        setHidden(new Set(cached.hidden));
        setDisappear(cached.disappear);
        setReactions(cached.reactions);
        setViews(new Set(cached.views));
      }
      const cachedMessages = cacheableMessages(cached?.messages ?? []);
      setMsgs(mergeQueuedMessages(cachedMessages, pending));
      readyToCache.current = true;
      if (!navigator.onLine) {
        setDenied(!cached && pending.length === 0);
        return;
      }

      const [{ data: m, error }, { data: mem }, { data: conv }, { data: hid }] = await Promise.all([
        supabase.from("messages").select(COLS).eq("conversation_id", id).order("created_at", { ascending: false }).limit(200),
        supabase.from("conversation_members").select("user_id, last_read_at, is_admin, profiles(id, username, display_name, avatar_url)").eq("conversation_id", id),
        supabase.from("conversations").select("messages_locked, disappear_seconds").eq("id", id).maybeSingle(),
        supabase.from("message_hidden").select("message_id").eq("user_id", me),
      ]);
      if (!alive) return;
      if (error || !mem?.length) {
        setDenied(!cached && pending.length === 0);
        return;
      }
      setLocked(!!conv?.messages_locked);
      setDisappear(conv?.disappear_seconds ?? 0);
      setHidden(new Set((hid ?? []).map((x) => x.message_id)));
      setIsAdmin(!!(mem ?? []).find((x) => x.user_id === me)?.is_admin);
      const list = (m ?? []).reverse() as Msg[];
      setMsgs(mergeQueuedMessages(list, pending));
      const map: Record<string, Record<string, string>> = {};
      if (list.length) {
        const { data: rx } = await supabase.from("message_reactions").select("message_id, user_id, emoji").in("message_id", list.map((x) => x.id));
        (rx ?? []).forEach((x) => { (map[x.message_id] ??= {})[x.user_id] = x.emoji; });
      }
      if (alive) setReactions(map);
      const once = list.filter((x) => x.view_once).map((x) => x.id);
      const { data: viewed } = once.length
        ? await supabase.from("message_views").select("message_id").in("message_id", once)
        : { data: [] };
      if (!alive) return;
      setViews(new Set((viewed ?? []).map((x) => x.message_id)));
      const o = mem.find((x) => x.user_id !== me);
      if (o) { setOther(o.profiles as Profile); setOtherRead(o.last_read_at); }
      markRead();
    })().catch(() => { if (alive && !navigator.onLine) setDenied(true); });
    const ch = supabase
      .channel(`chat-${id}-${Math.random().toString(36).slice(2)}`)
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "messages", filter: `conversation_id=eq.${id}` }, (p) => {
        const n = p.new as Msg;
        setMsgs((prev) => {
          const i = prev.findIndex((x) => x.client_id === n.client_id);
          if (i >= 0) { const c = [...prev]; c[i] = { ...n, localUrl: prev[i]!.localUrl }; return c; }
          return [...prev, n];
        });
        if (n.sender_id !== me) markRead();
      })
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "messages", filter: `conversation_id=eq.${id}` }, (p) => {
        const n = p.new as Msg;
        setMsgs((prev) => prev.map((x) => (x.id === n.id ? { ...x, ...n } : x)));
      })
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "conversations", filter: `id=eq.${id}` }, (p) => {
        const c = p.new as { messages_locked: boolean; disappear_seconds: number };
        setLocked(!!c.messages_locked);
        setDisappear(c.disappear_seconds ?? 0);
      })
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "conversation_members", filter: `conversation_id=eq.${id}` }, (p) => {
        const r = p.new as { user_id: string; last_read_at: string };
        if (r.user_id !== me) setOtherRead(r.last_read_at);
      })
      .on("postgres_changes", { event: "*", schema: "public", table: "message_reactions" }, (p) => {
        if (p.eventType === "DELETE") { const o = p.old as { message_id: string; user_id: string }; applyReaction(o.message_id, o.user_id, null); }
        else { const n = p.new as { message_id: string; user_id: string; emoji: string }; applyReaction(n.message_id, n.user_id, n.emoji); }
      })
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "message_views" }, (p) => {
        const v = p.new as { message_id: string };
        setViews((s) => new Set(s).add(v.message_id));
      })
      .subscribe();
    return () => { alive = false; readyToCache.current = false; supabase.removeChannel(ch); };
  }, [id, me, markRead]);

  useEffect(() => {
    if (!readyToCache.current) return;
    const snapshot: ChatSnapshot = {
      messages: cacheableMessages(msgs), other, otherRead, locked, isAdmin,
      hidden: [...hidden], disappear, reactions, views: [...views],
    };
    void writeOfflineSnapshot(me, "chat", snapshot, id).catch(() => {});
    const outbox = pendingTextMessages(msgs).map((m) => ({ ...m, file: undefined, localUrl: undefined }));
    void writeOfflineSnapshot(me, "outbox", outbox, id).catch(() => {});
  }, [id, me, msgs, other, otherRead, locked, isAdmin, hidden, disappear, reactions, views]);

  useEffect(() => { bottom.current?.scrollIntoView({ block: "end" }); }, [msgs.length]);

  const patch = (cid: string, p: Partial<Msg>) => setMsgs((prev) => prev.map((x) => (x.client_id === cid ? { ...x, ...p } : x)));

  const send = useCallback(async (m: Msg) => {
    if (sending.current.has(m.client_id)) return;
    if (!navigator.onLine) { patch(m.client_id, { status: "pending" }); return; }
    sending.current.add(m.client_id);
    patch(m.client_id, { status: "pending" });
    try {
      if (m.file && m.attachment_path && !m.uploaded) {
        const { error: upErr } = await supabase.storage.from("attachments").upload(m.attachment_path, m.file, { contentType: m.file.type || "application/octet-stream", upsert: false });
        if (upErr && !/exists|duplicate/i.test(upErr.message)) { patch(m.client_id, { status: "failed" }); return; }
        m.uploaded = true;
        patch(m.client_id, { uploaded: true });
      }
      const { data, error } = await supabase
        .from("messages")
        .insert({
          conversation_id: id, sender_id: me, body: m.body, client_id: m.client_id,
          attachment_path: m.attachment_path, attachment_kind: m.attachment_kind,
          attachment_name: m.attachment_name, attachment_size: m.attachment_size, view_once: m.view_once,
        })
        .select(COLS)
        .single();
      // A repeated client_id is a retry of an already accepted message, never a second send.
      if (error?.code === "23505") {
        const { data: existing, error: retryError } = await supabase.from("messages").select(COLS)
          .eq("conversation_id", id).eq("client_id", m.client_id).maybeSingle();
        if (retryError || !existing) { patch(m.client_id, { status: "failed" }); return; }
        setMsgs((prev) => prev.map((x) => (x.client_id === m.client_id ? { ...(existing as Msg), localUrl: x.localUrl } : x)));
        return;
      }
      if (error) { patch(m.client_id, { status: "failed" }); return; }
      if (data) setMsgs((prev) => prev.map((x) => (x.client_id === m.client_id ? { ...(data as Msg), localUrl: x.localUrl } : x)));
    } finally {
      sending.current.delete(m.client_id);
    }
  }, [id, me]);

  useEffect(() => {
    const flush = (includeFailed: boolean) => {
      if (!navigator.onLine) return;
      msgs.filter((m) => m.status === "pending" || (includeFailed && m.status === "failed")).forEach((m) => { void send(m); });
    };
    const onOnline = () => flush(true);
    flush(false);
    window.addEventListener("online", onOnline);
    return () => window.removeEventListener("online", onOnline);
  }, [msgs, send]);

  function base(body: string): Msg {
    return {
      id: crypto.randomUUID(), client_id: crypto.randomUUID(), sender_id: me, body, created_at: new Date().toISOString(),
      attachment_path: null, attachment_kind: null, attachment_name: null, attachment_size: null, view_once: false, status: "pending",
    };
  }

  function sendFiles(files: File[], viewOnce: boolean) {
    if (!navigator.onLine) { toast.error("Les fichiers nécessitent une connexion. Seuls les textes peuvent attendre."); return; }
    for (const f of files) {
      if (f.size > MAX_BYTES) { toast.error(`${f.name} dépasse 50 Mo`); continue; }
      const kind = kindOf(f.type);
      if (viewOnce && kind !== "image" && kind !== "video") { toast.error("Instantané : photo ou vidéo uniquement"); continue; }
      const m = base("");
      const safe = f.name.replace(/[^\w.\-]+/g, "_").slice(-80) || "fichier";
      m.attachment_path = `${id}/${me}/${m.client_id}-${safe}`;
      m.attachment_kind = kind;
      m.attachment_name = f.name.slice(0, 200);
      m.attachment_size = f.size;
      m.view_once = viewOnce;
      m.file = f;
      if (!viewOnce && kind !== "file") m.localUrl = URL.createObjectURL(f);
      setMsgs((prev) => [...prev, m]);
      send(m);
    }
  }

  async function openOnce(m: Msg) {
    if (!navigator.onLine) { toast.error("Les instantanés nécessitent une connexion"); return false; }
    const { error } = await supabase.from("message_views").insert({ message_id: m.id, user_id: me });
    if (error && error.code !== "23505") { toast.error("Impossible d'ouvrir"); return false; }
    setViews((s) => new Set(s).add(m.id));
    return !error;
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    const body = text.trim();
    if (!body) return;
    if (body.length > 4000) { toast.error("Message trop long"); return; }
    if (!navigator.onLine && tr.on) { toast.error("Désactivez la traduction pour écrire hors connexion"); return; }
    const m = base(body);
    setText("");
    if (!navigator.onLine) {
      setMsgs((prev) => [...prev, m]);
      toast.success("Message enregistré sur cet appareil. Envoi au retour du réseau.");
      return;
    }
    if (tr.on) {
      setMsgs((prev) => [...prev, m]);
      const r = await trFn({ data: { text: body, target: langName(tr.out) } }).catch((e: unknown) => { console.error("translate call failed", e); return { text: null, error: "Traduction impossible" }; });
      if (r.text) { m.body = r.text; patch(m.client_id, { body: r.text }); }
      else toast.error(`${r.error ?? "Traduction impossible"} — message envoyé tel quel`);
      send(m);
      return;
    }
    setMsgs((prev) => [...prev, m]);
    send(m);
  }

  if (denied) return <div className="p-10 text-center text-muted-foreground">{navigator.onLine ? "Discussion introuvable." : "Cette discussion n’a pas encore été chargée sur cet appareil."} <Link to="/chats" className="text-primary">Retour</Link></div>;

  return (
    <main className="mx-auto flex h-dvh max-w-2xl flex-col bg-background">
      <header className="flex items-center gap-3 border-b px-3 py-2.5">
        <Link to="/chats" aria-label="Retour" className="flex h-11 w-11 items-center justify-center rounded-full hover:bg-secondary"><ArrowLeft className="h-5 w-5" /></Link>
        {search !== null ? (
          <div className="relative flex-1">
            <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
            <input autoFocus value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Rechercher dans la discussion" aria-label="Rechercher dans la discussion"
              className="h-10 w-full rounded-full bg-secondary pl-9 pr-3 text-sm outline-none focus:ring-2 focus:ring-ring" />
          </div>
        ) : (
          <button onClick={() => setSettingsOpen(true)} className="flex min-w-0 flex-1 items-center gap-3 text-left">
            <UserAvatar name={other?.display_name ?? "?"} url={other?.avatar_url} size={40} />
            <h1 className="flex-1 truncate text-lg font-semibold">{other?.display_name ?? ""}</h1>
          </button>
        )}
        <button onClick={() => setTimerOpen((v) => !v)} aria-label="Messages éphémères" title="Messages éphémères" className={`relative flex h-11 w-11 items-center justify-center rounded-full transition-colors hover:bg-secondary ${disappear ? "text-primary" : ""}`}>
          <Timer className="h-5 w-5" />
          {disappear > 0 && <span className="absolute -bottom-0.5 left-1/2 -translate-x-1/2 rounded-full bg-primary px-1 text-[9px] font-bold leading-4 text-primary-foreground">{durLabel(disappear)}</span>}
        </button>
        <button onClick={() => setLockOpen(true)} aria-label="Verrouillage des messages" className={`flex h-11 w-11 items-center justify-center rounded-full transition-colors hover:bg-secondary ${locked ? "text-primary" : ""}`}>
          <Lock className="h-5 w-5" />
        </button>
        {search !== null ? (
          <button onClick={() => setSearch(null)} aria-label="Fermer la recherche" className="flex h-11 w-11 items-center justify-center rounded-full hover:bg-secondary"><X className="h-5 w-5" /></button>
        ) : (
          <button onClick={() => setSettingsOpen(true)} aria-label="Paramètres de la conversation" className="flex h-11 w-11 items-center justify-center rounded-full hover:bg-secondary"><MoreVertical className="h-5 w-5" /></button>
        )}
      </header>
      {tr.on && (
        <Link to="/chats" className="flex items-center justify-center gap-1.5 bg-primary/10 px-3 py-1.5 text-xs font-medium text-primary">
          <Languages className="h-3.5 w-3.5" aria-label="Traduction active" />
          <span title={`Reçus en ${langLabel(tr.lang)}`}>{tr.lang.toUpperCase()}</span>
          <ArrowLeftRight className="h-3 w-3" />
          <span title={`Envoyés en ${langLabel(tr.out)}`}>{tr.out.toUpperCase()}</span>
        </Link>
      )}

      {timerOpen && (
        <div className="flex items-center justify-center gap-2 border-b bg-card px-3 py-2 animate-in fade-in slide-in-from-top-2">
          {DURATIONS.map((d) => (
            <button key={d} onClick={() => chooseDisappear(d)} aria-label={d ? `Effacer après ${durLabel(d)}` : "Désactiver"} aria-pressed={disappear === d}
              className={`flex h-9 min-w-12 items-center justify-center gap-1 rounded-full px-3 text-sm font-semibold transition-colors ${disappear === d ? "bg-primary text-primary-foreground" : "bg-secondary"}`}>
              {d ? <><Timer className="h-3.5 w-3.5" />{durLabel(d)}</> : <TimerOff className="h-4 w-4" />}
            </button>
          ))}
        </div>
      )}
      <div className={`flex-1 overflow-y-auto bg-muted/40 px-3 py-4 ${prefs.bubble === "compact" ? "space-y-0.5" : "space-y-1.5"} ${prefs.wallpaper === "plain" ? "" : `wall-${prefs.wallpaper}`}`}>
        {search && !msgs.some((m) => m.body.toLowerCase().includes(search.toLowerCase())) && <p className="py-6 text-center text-sm text-muted-foreground">Aucun message trouvé</p>}
        {msgs.filter((m) => !hidden.has(m.id) && !(m.expires_at && new Date(m.expires_at).getTime() <= now) && (!search || (m.kind !== "system" && m.body.toLowerCase().includes(search.toLowerCase())))).map((m) => {
          const mine = m.sender_id === me;
          if (m.kind === "system") return (
            <div key={m.client_id} className="flex justify-center py-1 animate-in fade-in">
              <p className="max-w-[90%] rounded-xl bg-card px-3 py-1.5 text-center text-xs text-muted-foreground shadow-soft">{m.body}</p>
            </div>
          );
          if (m.deleted_at) return (
            <div key={m.client_id} className={`flex ${mine ? "justify-end" : "justify-start"}`}>
              <button onClick={() => setAction(m)} className="flex items-center gap-1.5 rounded-2xl border border-dashed px-3.5 py-2 text-sm italic text-muted-foreground">
                <Ban className="h-3.5 w-3.5" /> Message supprimé
              </button>
            </div>
          );
          const media = m.attachment_kind === "image" || m.attachment_kind === "video";
          return (
            <div key={m.client_id} className={`flex ${mine ? "justify-end" : "justify-start"}`}>
              <div onContextMenu={(e) => { if (m.status) return; e.preventDefault(); setAction(m); }} {...longPress(() => !m.status && setAction(m))} className={`max-w-[80%] select-none rounded-2xl shadow-soft ${media && !m.view_once ? "p-1" : "px-3.5 py-2"} ${mine ? "rounded-br-md bg-bubble-out text-bubble-out-foreground" : "rounded-bl-md bg-bubble-in text-bubble-in-foreground"}`}>
                {m.attachment_path && (m.view_once
                  ? <ViewOnceTile m={m} mine={mine} opened={views.has(m.id)} onOpen={() => openOnce(m)} />
                  : <AttachmentView m={m} mine={mine} />)}
                {m.body && (mine || !tr.on
                  ? <p className={`whitespace-pre-wrap break-words ${media && !m.view_once ? "px-2.5 pt-1" : ""}`}>{m.body}</p>
                  : <Translated id={m.id} body={m.body} lang={tr.lang} className={media && !m.view_once ? "px-2.5 pt-1" : ""} />)}
                <div className={`mt-0.5 flex items-center justify-end gap-1 text-[11px] opacity-80 ${media && !m.view_once ? "px-2 pb-1" : ""}`}>
                  {new Date(m.created_at).toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" })}
                  {m.expires_at && <Timer aria-label="Éphémère" className="h-3 w-3" />}
                  {mine && <Status m={m} read={!m.status && otherRead >= m.created_at} onRetry={() => send(m)} />}
                </div>
                <Reactions r={reactions[m.id]} me={me} onToggle={(e) => react(m, e)} />
              </div>
            </div>
          );
        })}
        <div ref={bottom} />
      </div>

      {(blocks.byMe || blocks.byOther) ? (
        <div className="border-t bg-background p-4 pb-[max(1rem,env(safe-area-inset-bottom))] text-center text-sm text-muted-foreground">
          {blocks.byMe ? <>Vous avez bloqué ce contact. <button onClick={() => setSettingsOpen(true)} className="font-semibold text-primary">Débloquer</button></> : "Vous ne pouvez plus répondre à cette discussion."}
        </div>
      ) : (
      <form onSubmit={submit} className="flex items-end gap-2 border-t bg-background p-3 pb-[max(0.75rem,env(safe-area-inset-bottom))]">
        {recording ? (
          <VoiceRecorder onCancel={() => setRecording(false)} onDone={(f) => { setRecording(false); sendFiles([f], false); }} />
        ) : (
          <>
            <button type="button" onClick={() => setMenu(true)} aria-label="Joindre" className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full hover:bg-secondary">
              <Paperclip className="h-5 w-5" />
            </button>
            <textarea
              aria-label="Message"
              rows={1}
              value={text}
              onChange={(e) => setText(e.target.value)}
              onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); submit(e); } }}
              placeholder="Message"
              className="max-h-32 min-h-11 flex-1 resize-none rounded-3xl bg-secondary px-4 py-2.5 outline-none focus:ring-2 focus:ring-ring"
            />
            {text.trim() ? (
              <button type="submit" aria-label="Envoyer" className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground">
                <SendHorizontal className="h-5 w-5" />
              </button>
            ) : (
              <button type="button" onClick={() => setRecording(true)} aria-label="Message vocal" className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground">
                <Mic className="h-5 w-5" />
              </button>
            )}
          </>
        )}
      </form>
      )}
      {settingsOpen && (
        <ConversationSettings me={me} convId={id} other={other} msgs={msgs} locked={locked} blockedByMe={blocks.byMe}
          tr={tr} trCustom={trCustom} onTr={setConvTr} onTrReset={resetConvTr}
          onSearch={() => setSearch("")} onLock={() => setLockOpen(true)}
          onBlockChange={(b) => setBlocks((x) => ({ ...x, byMe: b }))}
          onCleared={(ids) => setHidden((h) => new Set([...h, ...ids]))}
          onClose={() => setSettingsOpen(false)} />
      )}
      {lockOpen && <LockSettings convId={id} locked={locked} isAdmin={isAdmin} onChange={setLocked} onClose={() => setLockOpen(false)} />}
      {action && (
        <MessageActions
          body={action.body}
          messageId={action.id}
          canDeleteForAll={action.sender_id === me && !action.deleted_at}
          locked={locked}
          myReaction={reactions[action.id]?.[me]}
          onReact={(e) => { react(action, e); setAction(null); }}
          onClose={() => setAction(null)}
          onHidden={() => setHidden((s) => new Set(s).add(action.id))}
          onDeleted={() => setMsgs((prev) => prev.map((x) => (x.id === action.id ? { ...x, deleted_at: new Date().toISOString(), body: "", attachment_path: null } : x)))}
        />
      )}
      {menu && <AttachMenu onClose={() => setMenu(false)} onPick={sendFiles} />}
    </main>
  );
}

const trCache = new Map<string, Promise<{ text: string | null; error: string | null }>>();

function Translated({ id, body, lang, className }: { id: string; body: string; lang: string; className: string }) {
  const fn = useServerFn(translateText);
  const [out, setOut] = useState<string | null>(null);
  const [err, setErr] = useState<string | false>(false);
  const [orig, setOrig] = useState(false);
  useEffect(() => {
    let alive = true;
    setOut(null); setErr(false);
    const key = `${id}:${lang}`;
    const target = langName(lang);
    let p = trCache.get(key);
    if (!p) { p = fn({ data: { text: body, target } }).catch((e: unknown) => { console.error("translate call failed", e); return { text: null, error: "Traduction impossible" }; }); trCache.set(key, p); }
    p.then((r) => { if (!alive) return; if (r.text) setOut(r.text); else { setErr(r.error ?? "Traduction impossible"); trCache.delete(key); } });
    return () => { alive = false; };
  }, [id, body, lang, fn]);
  const changed = out !== null && out !== body;
  return (
    <div className={className}>
      <p className="whitespace-pre-wrap break-words">{orig || !changed ? body : out}</p>
      {out === null && !err && <span className="text-[11px] opacity-70">Traduction…</span>}
      {err && <span className="text-[11px] opacity-70">{err}</span>}
      {changed && (
        <button type="button" onClick={() => setOrig((v) => !v)} className="text-[11px] font-medium opacity-70 underline">
          {orig ? "Voir la traduction" : "Traduit · voir l'original"}
        </button>
      )}
    </div>
  );
}

function Status({ m, read, onRetry }: { m: Msg; read: boolean; onRetry: () => void }) {
  if (m.status === "pending") return <Clock aria-label="En attente" className="h-3.5 w-3.5" />;
  if (m.status === "failed")
    return (
      <button onClick={onRetry} aria-label="Échec, réessayer" title="Échec, réessayer" className="flex items-center">
        <AlertCircle className="h-3.5 w-3.5" />
      </button>
    );
  if (read) return <CheckCheck aria-label="Lu" className="h-4 w-4" />;
  return <Check aria-label="Envoyé" className="h-3.5 w-3.5" />;
}

function longPress(fn: () => void) {
  let t: ReturnType<typeof setTimeout> | undefined;
  const clear = () => { if (t) clearTimeout(t); t = undefined; };
  return {
    onTouchStart: () => { clear(); t = setTimeout(fn, 500); },
    onTouchEnd: clear,
    onTouchMove: clear,
  };
}

const DURATIONS = [0, 3600, 86400, 604800, 7776000];
function durLabel(s: number) { return s >= 7776000 ? "90j" : s >= 604800 ? "7j" : s >= 86400 ? "24h" : "1h"; }

function Reactions({ r, me, onToggle }: { r: Record<string, string> | undefined; me: string; onToggle: (e: string) => void }) {
  if (!r) return null;
  const counts = new Map<string, number>();
  Object.values(r).forEach((e) => counts.set(e, (counts.get(e) ?? 0) + 1));
  if (!counts.size) return null;
  return (
    <div className="-mb-3 mt-1 flex flex-wrap justify-end gap-1">
      {[...counts].map(([e, n]) => (
        <button key={e} type="button" onClick={() => onToggle(e)} aria-label={`Réaction ${e}`}
          className={`flex items-center gap-0.5 rounded-full border bg-card px-1.5 text-xs text-foreground shadow-soft animate-in zoom-in ${r[me] === e ? "border-primary" : "border-border"}`}>
          {e}{n > 1 && <span className="font-semibold">{n}</span>}
        </button>
      ))}
    </div>
  );
}
