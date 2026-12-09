import { useEffect, useRef, useState } from "react";
import { ArrowLeft, Crop, ImageIcon, Loader2, Smile, Type, X } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { BG_COLORS, STICKERS, TEXT_COLORS } from "./data";
import { Overlay } from "@/components/Overlay";

type Step = "pick" | "edit" | "preview";
type Aspect = "9:16" | "1:1" | "orig";

export function GrinComposer({ me, onClose, onPublished }: { me: string; onClose: () => void; onPublished: () => void }) {
  const [step, setStep] = useState<Step>("pick");
  const [kind, setKind] = useState<"text" | "image" | "video">("text");
  const [file, setFile] = useState<File | null>(null);
  const [srcUrl, setSrcUrl] = useState<string | null>(null);
  const [text, setText] = useState("");
  const [bg, setBg] = useState<string>(BG_COLORS[0]!);
  const [color, setColor] = useState<string>(TEXT_COLORS[0]!);
  const [stickers, setStickers] = useState<string[]>([]);
  const [aspect, setAspect] = useState<Aspect>("9:16");
  const [zoom, setZoom] = useState(1);
  const [pan, setPan] = useState({ x: 0, y: 0 });
  const [panel, setPanel] = useState<"crop" | "text" | "stickers" | null>(null);
  const [rendered, setRendered] = useState<{ blob: Blob; url: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const imgRef = useRef<HTMLImageElement | null>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const drag = useRef<{ x: number; y: number } | null>(null);

  useEffect(() => () => { if (srcUrl) URL.revokeObjectURL(srcUrl); }, [srcUrl]);

  const pickFile = (f: File | undefined) => {
    if (!f) return;
    if (f.size > 50 * 1024 * 1024) return void toast.error("Fichier trop lourd (50 Mo max)");
    const k = f.type.startsWith("video/") ? "video" : f.type.startsWith("image/") ? "image" : null;
    if (!k) return void toast.error("Choisis une photo ou une vidéo");
    const url = URL.createObjectURL(f);
    setFile(f); setSrcUrl(url); setKind(k); setZoom(1); setPan({ x: 0, y: 0 });
    if (k === "image") {
      const img = new Image();
      img.onload = () => { imgRef.current = img; setStep("edit"); };
      img.src = url;
    } else setStep("edit");
  };

  // Draw image editor canvas
  useEffect(() => {
    if (kind !== "image" || step !== "edit") return;
    const img = imgRef.current, cv = canvasRef.current;
    if (!img || !cv) return;
    draw(cv, img, aspect, zoom, pan, text, color, stickers);
  }, [kind, step, aspect, zoom, pan, text, color, stickers]);

  const toPreview = async () => {
    if (kind === "text" && !text.trim()) return void toast.error("Écris quelque chose");
    if (kind === "image" && canvasRef.current) {
      const blob = await new Promise<Blob | null>((r) => canvasRef.current!.toBlob(r, "image/jpeg", 0.9));
      if (!blob) return void toast.error("Impossible de préparer l'image");
      if (rendered) URL.revokeObjectURL(rendered.url);
      setRendered({ blob, url: URL.createObjectURL(blob) });
    }
    setPanel(null);
    setStep("preview");
  };

  const publish = async () => {
    setBusy(true);
    try {
      let media_path: string | null = null;
      if (kind !== "text") {
        const body = kind === "image" ? rendered!.blob : file!;
        const ext = kind === "image" ? "jpg" : (file!.name.split(".").pop() || "mp4");
        media_path = `${me}/${crypto.randomUUID()}.${ext}`;
        const { error } = await supabase.storage.from("grins").upload(media_path, body, { contentType: kind === "image" ? "image/jpeg" : file!.type });
        if (error) throw error;
      }
      const { error } = await supabase.from("daily_grins").insert({
        author_id: me, kind, media_path,
        body: kind === "image" ? "" : text.trim() + (kind === "text" && stickers.length ? `\n${stickers.join(" ")}` : ""),
        bg, text_color: color,
      });
      if (error) { if (media_path) await supabase.storage.from("grins").remove([media_path]); throw error; }
      toast.success("Ton Grin du jour est en ligne");
      onPublished();
    } catch {
      toast.error("Publication impossible, réessaie");
    } finally { setBusy(false); }
  };

  const onPointerDown = (e: React.PointerEvent) => { drag.current = { x: e.clientX, y: e.clientY }; (e.target as HTMLElement).setPointerCapture(e.pointerId); };
  const onPointerMove = (e: React.PointerEvent) => {
    if (!drag.current || !canvasRef.current) return;
    const r = canvasRef.current.getBoundingClientRect();
    const dx = (e.clientX - drag.current.x) / r.width, dy = (e.clientY - drag.current.y) / r.height;
    drag.current = { x: e.clientX, y: e.clientY };
    setPan((p) => ({ x: clamp(p.x + dx, -1, 1), y: clamp(p.y + dy, -1, 1) }));
  };

  return (
    <Overlay className="fixed inset-0 z-50 mx-auto flex w-full flex-col overflow-x-hidden bg-background text-foreground md:max-w-lg md:border-x md:border-border animate-in fade-in slide-in-from-bottom-4 duration-300">
      <header className="flex items-center gap-2 border-b border-border/60 px-3 pb-2 pt-[max(0.75rem,env(safe-area-inset-top))]">
        <button onClick={() => (step === "pick" ? onClose() : setStep(step === "preview" ? "edit" : "pick"))} aria-label="Retour" className="flex h-11 w-11 items-center justify-center rounded-full transition-colors hover:bg-secondary">
          {step === "pick" ? <X className="h-6 w-6" /> : <ArrowLeft className="h-6 w-6" />}
        </button>
        <h2 className="flex-1 font-display text-lg font-bold">{step === "preview" ? "Aperçu" : "Mon Grin"}</h2>
        {step === "edit" && (
          <div className="flex gap-1">
            {kind === "image" && <Tool on={panel === "crop"} label="Recadrer" onClick={() => setPanel(panel === "crop" ? null : "crop")}><Crop className="h-5 w-5" /></Tool>}
            {kind !== "text" && <Tool on={panel === "text"} label="Texte" onClick={() => setPanel(panel === "text" ? null : "text")}><Type className="h-5 w-5" /></Tool>}
            <Tool on={panel === "stickers"} label="Emojis et autocollants" onClick={() => setPanel(panel === "stickers" ? null : "stickers")}><Smile className="h-5 w-5" /></Tool>
          </div>
        )}
      </header>

      <div className="relative flex min-h-0 flex-1 items-center justify-center p-3">
        {step === "pick" && (
          <div className="grid w-full max-w-sm grid-cols-2 gap-3">
            <button onClick={() => fileInput.current?.click()} aria-label="Photo / Vidéo" title="Photo / Vidéo" className="flex aspect-[3/4] items-center justify-center rounded-3xl border border-border bg-secondary text-secondary-foreground transition-colors hover:bg-accent active:scale-95">
              <ImageIcon className="h-10 w-10" />
            </button>
            <button onClick={() => { setKind("text"); setStep("edit"); }} aria-label="Texte" title="Texte" className="flex aspect-[3/4] items-center justify-center rounded-3xl bg-primary text-primary-foreground transition-transform active:scale-95">
              <Type className="h-10 w-10" />
            </button>
            <input ref={fileInput} type="file" accept="image/*,video/*" hidden onChange={(e) => { pickFile(e.target.files?.[0]); e.target.value = ""; }} />
          </div>
        )}

        {step === "edit" && kind === "text" && (
          <div className="flex aspect-[9/16] max-h-full w-full max-w-[min(100%,calc((100dvh-16rem)*9/16))] items-center justify-center overflow-y-auto rounded-3xl p-5 sm:p-6 transition-colors duration-300" style={{ background: bg }}>
            <div className="w-full text-center">
              <textarea autoFocus value={text} onChange={(e) => setText(e.target.value.slice(0, 600))} placeholder="Écris ton Grin…" aria-label="Texte du Grin" rows={5}
                className="w-full resize-none bg-transparent text-center font-display text-2xl font-bold leading-snug outline-none sm:text-3xl placeholder:opacity-60" style={{ color }} />
              {stickers.length > 0 && <div className="text-4xl">{stickers.join(" ")}</div>}
            </div>
          </div>
        )}

        {step === "edit" && kind === "image" && (
          <canvas ref={canvasRef} onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={() => (drag.current = null)}
            className="max-h-full max-w-full touch-none rounded-3xl" style={{ cursor: "grab" }} aria-label="Éditeur photo, glisser pour cadrer" />
        )}

        {(step === "edit" || step === "preview") && kind === "video" && srcUrl && (
          <div className="relative flex h-full max-w-full min-w-0 items-center">
            <video src={srcUrl} autoPlay loop muted={step === "edit"} playsInline className="max-h-full max-w-full rounded-3xl" />
            {text && <p className="absolute inset-x-4 bottom-10 whitespace-pre-wrap text-center text-2xl font-bold drop-shadow-lg" style={{ color }}>{text}</p>}
          </div>
        )}

        {step === "preview" && kind === "image" && rendered && <img src={rendered.url} alt="Aperçu du Grin" className="max-h-full max-w-full rounded-3xl animate-in zoom-in-95" />}
        {step === "preview" && kind === "text" && (
          <div className="flex aspect-[9/16] max-h-full w-full max-w-[min(100%,calc((100dvh-12rem)*9/16))] items-center justify-center overflow-y-auto rounded-3xl p-5 sm:p-8 animate-in zoom-in-95" style={{ background: bg }}>
            <p className="whitespace-pre-wrap break-words text-center font-display text-2xl font-bold sm:text-3xl" style={{ color }}>{text}{stickers.length ? `\n${stickers.join(" ")}` : ""}</p>
          </div>
        )}
      </div>

      {step === "edit" && (
        <div className="space-y-3 px-4 pb-[max(1rem,env(safe-area-inset-bottom))]">
          {panel === "crop" && (
            <div className="space-y-3 animate-in slide-in-from-bottom-2">
              <div className="flex flex-wrap justify-center gap-2">
                {(["9:16", "1:1", "orig"] as Aspect[]).map((a) => (
                  <button key={a} onClick={() => { setAspect(a); setPan({ x: 0, y: 0 }); }} className={`rounded-full px-4 py-1.5 text-sm font-semibold transition-colors ${aspect === a ? "bg-primary text-primary-foreground" : "bg-secondary text-secondary-foreground hover:bg-accent"}`}>{a === "orig" ? "Original" : a}</button>
                ))}
              </div>
              <label className="flex items-center gap-3 text-sm">Zoom
                <input type="range" min={1} max={3} step={0.01} value={zoom} onChange={(e) => setZoom(+e.target.value)} className="flex-1 accent-[var(--primary)]" />
              </label>
            </div>
          )}
          {panel === "text" && (
            <input autoFocus value={text} onChange={(e) => setText(e.target.value.slice(0, 200))} placeholder="Ajouter un texte…" aria-label="Texte sur le média"
              className="h-11 w-full rounded-full border border-input bg-secondary px-4 text-foreground outline-none placeholder:text-muted-foreground focus:border-primary animate-in slide-in-from-bottom-2" />
          )}
          {panel === "stickers" && (
            <div className="flex flex-wrap justify-center gap-1 animate-in slide-in-from-bottom-2">
              {STICKERS.map((s) => (
                <button key={s} onClick={() => setStickers((p) => (p.length >= 8 ? p : [...p, s]))} className="flex h-11 w-11 items-center justify-center rounded-full text-2xl transition-colors hover:bg-secondary active:scale-90">{s}</button>
              ))}
              {stickers.length > 0 && <button onClick={() => setStickers([])} className="h-11 rounded-full px-3 text-sm underline">Effacer</button>}
            </div>
          )}
          {(kind === "text" || panel === "text") && (
            <Swatches label="Couleur du texte" colors={TEXT_COLORS} value={color} onChange={setColor} />
          )}
          {kind === "text" && <Swatches label="Arrière-plan" colors={BG_COLORS} value={bg} onChange={setBg} />}
          <button onClick={toPreview} className="h-12 w-full rounded-2xl bg-primary font-semibold text-primary-foreground transition-transform active:scale-[0.98]">Aperçu</button>
        </div>
      )}
      {step === "preview" && (
        <div className="px-4 pb-[max(1rem,env(safe-area-inset-bottom))]">
          <button onClick={publish} disabled={busy} className="flex h-12 w-full items-center justify-center gap-2 rounded-2xl bg-primary font-semibold text-primary-foreground disabled:opacity-60">
            {busy && <Loader2 className="h-5 w-5 animate-spin" />} Publier mon Grin
          </button>
          <p className="mt-2 text-center text-xs text-muted-foreground">Visible 24 h, puis supprimé automatiquement</p>
        </div>
      )}
    </Overlay>
  );
}

function Tool({ on, label, onClick, children }: { on: boolean; label: string; onClick: () => void; children: React.ReactNode }) {
  return <button onClick={onClick} aria-label={label} aria-pressed={on} className={`flex h-11 w-11 items-center justify-center rounded-full transition-colors ${on ? "bg-primary text-primary-foreground" : "hover:bg-secondary"}`}>{children}</button>;
}

function Swatches({ label, colors, value, onChange }: { label: string; colors: string[]; value: string; onChange: (c: string) => void }) {
  return (
    <div className="flex items-center gap-2" role="radiogroup" aria-label={label}>
      <span className="w-20 shrink-0 text-xs sm:w-28 text-muted-foreground">{label}</span>
      <div className="flex min-w-0 flex-wrap gap-2">
        {colors.map((c) => (
          <button key={c} role="radio" aria-checked={value === c} aria-label={c} onClick={() => onChange(c)}
            className={`h-7 w-7 rounded-full border-2 transition-transform ${value === c ? "scale-110 border-foreground" : "border-border"}`} style={{ background: c }} />
        ))}
      </div>
    </div>
  );
}

const clamp = (v: number, a: number, b: number) => Math.min(b, Math.max(a, v));

function draw(cv: HTMLCanvasElement, img: HTMLImageElement, aspect: Aspect, zoom: number, pan: { x: number; y: number }, text: string, color: string, stickers: string[]) {
  const ratio = aspect === "9:16" ? 9 / 16 : aspect === "1:1" ? 1 : img.naturalWidth / img.naturalHeight;
  const W = ratio >= 1 ? 1080 : Math.round(1920 * ratio);
  const H = Math.round(W / ratio);
  cv.width = W; cv.height = H;
  const ctx = cv.getContext("2d")!;
  ctx.fillStyle = "#000"; ctx.fillRect(0, 0, W, H);
  const s = Math.max(W / img.naturalWidth, H / img.naturalHeight) * zoom;
  const dw = img.naturalWidth * s, dh = img.naturalHeight * s;
  const maxX = (dw - W) / 2, maxY = (dh - H) / 2;
  const x = (W - dw) / 2 + clamp(pan.x * W, -maxX, maxX);
  const y = (H - dh) / 2 + clamp(pan.y * H, -maxY, maxY);
  ctx.drawImage(img, x, y, dw, dh);
  ctx.textAlign = "center";
  if (stickers.length) {
    ctx.font = `${Math.round(W * 0.12)}px system-ui, "Apple Color Emoji", "Segoe UI Emoji"`;
    ctx.fillText(stickers.join(" "), W / 2, H * 0.2);
  }
  if (text.trim()) {
    const fs = Math.round(W * 0.07);
    ctx.font = `700 ${fs}px Sora, system-ui, sans-serif`;
    const lines = wrap(ctx, text.trim(), W * 0.86);
    const startY = H * 0.78 - ((lines.length - 1) * fs * 1.25) / 2;
    ctx.shadowColor = "rgba(0,0,0,0.55)"; ctx.shadowBlur = fs * 0.4;
    ctx.fillStyle = color;
    lines.forEach((l, i) => ctx.fillText(l, W / 2, startY + i * fs * 1.25));
    ctx.shadowBlur = 0;
  }
}

function wrap(ctx: CanvasRenderingContext2D, text: string, max: number) {
  const out: string[] = [];
  for (const para of text.split("\n")) {
    let line = "";
    for (const w of para.split(" ")) {
      const t = line ? `${line} ${w}` : w;
      if (ctx.measureText(t).width > max && line) { out.push(line); line = w; } else line = t;
    }
    out.push(line);
  }
  return out;
}
