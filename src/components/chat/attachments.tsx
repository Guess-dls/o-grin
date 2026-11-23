import { useEffect, useRef, useState } from "react";
import { Camera, Download, Eye, FileText, Flame, ImageIcon, Loader2, Mic, Square, Trash2, X } from "lucide-react";
import { useSettings } from "@/lib/preferences";
import { usePrivateMedia } from "@/lib/offline-media";

export type Kind = "image" | "video" | "audio" | "file";

export function kindOf(mime: string): Kind {
  if (mime.startsWith("image/")) return "image";
  if (mime.startsWith("video/")) return "video";
  if (mime.startsWith("audio/")) return "audio";
  return "file";
}

export function formatSize(n: number | null | undefined) {
  if (!n) return "";
  if (n < 1024) return `${n} o`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(0)} Ko`;
  return `${(n / 1024 / 1024).toFixed(1)} Mo`;
}

export function useSignedUrl(path: string | null | undefined, enabled = true, ttl = 3600) {
  return usePrivateMedia("attachments", path, enabled, ttl);
}

export type AttachmentMsg = {
  attachment_path: string | null;
  attachment_kind: string | null;
  attachment_name: string | null;
  attachment_size: number | null;
  view_once: boolean;
  localUrl?: string | undefined;
};

export function AttachmentView({ m, mine }: { m: AttachmentMsg; mine: boolean }) {
  const { prefs } = useSettings();
  const auto = mine || (m.attachment_kind === "image" ? prefs.autoImages : m.attachment_kind === "video" ? prefs.autoVideos : m.attachment_kind === "file" ? prefs.autoDocuments : true);
  const [load, setLoad] = useState(false);
  const remote = useSignedUrl(m.localUrl ? null : m.attachment_path, auto || load);
  if (!auto && !load && !m.localUrl) return (
    <button type="button" onClick={() => setLoad(true)} className="flex items-center gap-2 rounded-xl bg-foreground/10 px-3 py-3 text-sm font-semibold">
      <Download className="h-4 w-4" /> {m.attachment_name ?? "Charger"} {formatSize(m.attachment_size)}
    </button>
  );
  const src = m.localUrl ?? remote.url;
  if (remote.error) return <p className="text-sm opacity-80">Fichier indisponible</p>;
  switch (m.attachment_kind) {
    case "image":
      return src ? (
        <a href={src} target="_blank" rel="noreferrer">
          <img src={src} alt={m.attachment_name ?? "Image"} className="max-h-80 w-full rounded-xl object-cover" loading="lazy" />
        </a>
      ) : <Placeholder />;
    case "video":
      return src ? <video src={src} controls playsInline preload="metadata" className="max-h-80 w-full rounded-xl bg-foreground/10" /> : <Placeholder />;
    case "audio":
      return src ? <audio src={src} controls preload="metadata" className="w-60 max-w-full" aria-label="Message vocal" /> : <Placeholder small />;
    default:
      return (
        <a href={src ?? undefined} download={m.attachment_name ?? undefined} target="_blank" rel="noreferrer"
          className={`flex items-center gap-3 rounded-xl p-2.5 ${mine ? "bg-primary-foreground/15" : "bg-secondary"}`}>
          <FileText className="h-8 w-8 shrink-0" />
          <div className="min-w-0 flex-1">
            <div className="truncate text-sm font-semibold">{m.attachment_name}</div>
            <div className="text-xs opacity-75">{formatSize(m.attachment_size)}</div>
          </div>
          {src && <Download className="h-5 w-5 shrink-0" />}
        </a>
      );
  }
}

function Placeholder({ small }: { small?: boolean }) {
  return (
    <div className={`flex items-center justify-center rounded-xl bg-foreground/10 ${small ? "h-10 w-60" : "h-48 w-60"}`}>
      <Loader2 className="h-5 w-5 animate-spin" />
    </div>
  );
}

/** View-once tile. Recipient may open it once; the server refuses the file afterwards. */
export function ViewOnceTile({ m, mine, opened, onOpen }: { m: AttachmentMsg; mine: boolean; opened: boolean; onOpen: () => Promise<boolean> }) {
  const [viewing, setViewing] = useState(false);
  const label = m.attachment_kind === "video" ? "Vidéo instantanée" : "Photo instantanée";
  if (mine) {
    return (
      <div className="flex items-center gap-2 py-1">
        <Flame className="h-5 w-5" />
        <span className="text-sm font-semibold">{label}</span>
        <span className="text-xs opacity-80">· {opened ? "Ouverte" : "Non ouverte"}</span>
      </div>
    );
  }
  if (opened && !viewing) {
    return (
      <div className="flex items-center gap-2 py-1 opacity-70">
        <Eye className="h-5 w-5" />
        <span className="text-sm">{label} · Ouverte</span>
      </div>
    );
  }
  return (
    <>
      <button
        onClick={async () => { if (await onOpen()) setViewing(true); }}
        className="flex items-center gap-2 py-1 text-left"
      >
        <Flame className="h-5 w-5 text-primary" />
        <span className="text-sm font-semibold">{label} · Toucher pour voir</span>
      </button>
      {viewing && <ViewOnceOverlay m={m} onClose={() => setViewing(false)} />}
    </>
  );
}

function ViewOnceOverlay({ m, onClose }: { m: AttachmentMsg; onClose: () => void }) {
  const { url, error } = useSignedUrl(m.attachment_path, true, 60);
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-background text-foreground" onContextMenu={(e) => e.preventDefault()}>
      <button onClick={onClose} aria-label="Fermer" className="absolute right-4 top-4 z-10 flex h-11 w-11 items-center justify-center rounded-full bg-secondary text-secondary-foreground transition-colors hover:bg-accent">
        <X className="h-6 w-6" />
      </button>
      {error && <p>Déjà ouvert</p>}
      {url && m.attachment_kind === "image" && <img src={url} alt="" className="max-h-full max-w-full select-none object-contain" draggable={false} />}
      {url && m.attachment_kind === "video" && <video src={url} autoPlay playsInline controls={false} onEnded={onClose} className="max-h-full max-w-full" />}
      {!url && !error && <Loader2 className="h-8 w-8 animate-spin text-primary" />}
    </div>
  );
}

export function AttachMenu({ onPick, onClose }: { onPick: (files: File[], viewOnce: boolean) => void; onClose: () => void }) {
  const media = useRef<HTMLInputElement>(null);
  const doc = useRef<HTMLInputElement>(null);
  const snap = useRef<HTMLInputElement>(null);
  const handle = (viewOnce: boolean) => (e: React.ChangeEvent<HTMLInputElement>) => {
    const files = Array.from(e.target.files ?? []);
    e.target.value = "";
    if (files.length) onPick(files, viewOnce);
    onClose();
  };
  const items = [
    { icon: ImageIcon, label: "Photo / Vidéo", ref: media },
    { icon: FileText, label: "Document", ref: doc },
    { icon: Camera, label: "Instantané", ref: snap },
  ];
  return (
    <div className="fixed inset-0 z-30 flex items-end bg-foreground/30" onClick={onClose}>
      <div className="mx-auto w-full max-w-2xl rounded-t-3xl bg-card p-5 pb-[max(1.25rem,env(safe-area-inset-bottom))]" onClick={(e) => e.stopPropagation()}>
        <div className="grid grid-cols-3 gap-3">
          {items.map(({ icon: Icon, label, ref }) => (
            <button key={label} onClick={() => ref.current?.click()} className="flex flex-col items-center gap-2 rounded-2xl p-3 hover:bg-secondary">
              <span className="flex h-14 w-14 items-center justify-center rounded-2xl bg-primary text-primary-foreground"><Icon className="h-6 w-6" /></span>
              <span className="text-sm font-medium">{label}</span>
            </button>
          ))}
        </div>
        <input ref={media} type="file" accept="image/*,video/*" multiple hidden onChange={handle(false)} />
        <input ref={doc} type="file" multiple hidden onChange={handle(false)} />
        <input ref={snap} type="file" accept="image/*,video/*" capture="environment" hidden onChange={handle(true)} />
      </div>
    </div>
  );
}

export function VoiceRecorder({ onDone, onCancel }: { onDone: (f: File) => void; onCancel: () => void }) {
  const [secs, setSecs] = useState(0);
  const [err, setErr] = useState<string | null>(null);
  const rec = useRef<MediaRecorder | null>(null);
  const chunks = useRef<Blob[]>([]);
  const cancelled = useRef(false);

  useEffect(() => {
    let stream: MediaStream | null = null;
    let timer: ReturnType<typeof setInterval> | undefined;
    navigator.mediaDevices?.getUserMedia({ audio: true }).then((s) => {
      stream = s;
      const type = ["audio/webm;codecs=opus", "audio/mp4", "audio/webm"].find((t) => MediaRecorder.isTypeSupported(t)) ?? "";
      const r = new MediaRecorder(s, type ? { mimeType: type } : undefined);
      r.ondataavailable = (e) => e.data.size && chunks.current.push(e.data);
      r.onstop = () => {
        s.getTracks().forEach((t) => t.stop());
        if (cancelled.current) return;
        const mime = r.mimeType || "audio/webm";
        const ext = mime.includes("mp4") ? "m4a" : "webm";
        onDone(new File(chunks.current, `vocal-${Date.now()}.${ext}`, { type: mime }));
      };
      r.start();
      rec.current = r;
      timer = setInterval(() => setSecs((x) => x + 1), 1000);
    }).catch(() => setErr("Micro non autorisé"));
    return () => { clearInterval(timer); stream?.getTracks().forEach((t) => t.stop()); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const stop = (cancel: boolean) => {
    cancelled.current = cancel;
    if (rec.current?.state === "recording") rec.current.stop();
    if (cancel) onCancel();
  };

  return (
    <div className="flex flex-1 items-center gap-3 rounded-3xl bg-secondary px-2 py-1.5">
      <button type="button" onClick={() => stop(true)} aria-label="Annuler" className="flex h-9 w-9 items-center justify-center rounded-full text-destructive"><Trash2 className="h-5 w-5" /></button>
      {err ? <span className="flex-1 text-sm text-destructive">{err}</span> : (
        <span className="flex flex-1 items-center gap-2 text-sm font-medium">
          <span className="h-2.5 w-2.5 animate-pulse rounded-full bg-destructive" />
          {Math.floor(secs / 60)}:{String(secs % 60).padStart(2, "0")}
        </span>
      )}
      {!err && (
        <button type="button" onClick={() => stop(false)} aria-label="Envoyer le vocal" className="flex h-9 w-9 items-center justify-center rounded-full bg-primary text-primary-foreground"><Square className="h-4 w-4" /></button>
      )}
    </div>
  );
}

export { Mic };
