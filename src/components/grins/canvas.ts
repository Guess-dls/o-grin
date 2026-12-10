export type Aspect = "9:16" | "1:1" | "orig";

export const clamp = (v: number, a: number, b: number) => Math.min(b, Math.max(a, v));

/** Canvas pixel size for the requested ratio (9:16 and 1:1 stay portrait/square). */
export function frameSize(ratio: number) {
  const W = ratio >= 1 ? 1080 : Math.round(1920 * ratio);

  return { W, H: Math.round(W / ratio) };
}

/**
 * Destination rectangle of the photo inside the frame.
 *
 * The whole image is always visible: it is scaled to fit inside the frame
 * (never cropped), then the zoom is applied on top. Panning is clamped so the
 * photo can never be dragged outside the frame.
 */
export function fitRect(
  naturalWidth: number,
  naturalHeight: number,
  frameWidth: number,
  frameHeight: number,
  zoom = 1,
  pan: { x: number; y: number } = { x: 0, y: 0 }
) {
  const fit = Math.min(frameWidth / naturalWidth, frameHeight / naturalHeight);
  const scale = fit * Math.max(1, zoom);
  const dw = naturalWidth * scale;
  const dh = naturalHeight * scale;

  const maxX = Math.max(0, (dw - frameWidth) / 2);
  const maxY = Math.max(0, (dh - frameHeight) / 2);

  return {
    x: (frameWidth - dw) / 2 + clamp(pan.x * frameWidth, -maxX, maxX),
    y: (frameHeight - dh) / 2 + clamp(pan.y * frameHeight, -maxY, maxY),
    dw,
    dh,
  };
}

export function wrap(ctx: CanvasRenderingContext2D, text: string, max: number) {
  const out: string[] = [];

  for (const para of text.split("\n")) {
    let line = "";

    for (const w of para.split(" ")) {
      const t = line ? `${line} ${w}` : w;

      if (ctx.measureText(t).width > max && line) {
        out.push(line);
        line = w;
      } else {
        line = t;
      }
    }

    out.push(line);
  }

  return out;
}

/** Renders the Grin being published: the photo stays entirely inside the frame. */
export function drawGrinCanvas(
  cv: HTMLCanvasElement,
  img: HTMLImageElement,
  aspect: Aspect,
  zoom: number,
  pan: { x: number; y: number },
  text: string,
  color: string,
  stickers: string[]
) {
  const ratio =
    aspect === "9:16" ? 9 / 16 : aspect === "1:1" ? 1 : img.naturalWidth / img.naturalHeight;

  const { W, H } = frameSize(ratio);

  cv.width = W;
  cv.height = H;

  const ctx = cv.getContext("2d");

  if (!ctx) return;

  ctx.fillStyle = "#000";
  ctx.fillRect(0, 0, W, H);

  const { x, y, dw, dh } = fitRect(img.naturalWidth, img.naturalHeight, W, H, zoom, pan);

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

    ctx.shadowColor = "rgba(0,0,0,0.55)";
    ctx.shadowBlur = fs * 0.4;
    ctx.fillStyle = color;
    lines.forEach((l, i) => ctx.fillText(l, W / 2, startY + i * fs * 1.25));
    ctx.shadowBlur = 0;
  }
}
