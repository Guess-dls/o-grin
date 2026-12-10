import { describe, expect, it } from "vitest";
import { fitRect, frameSize } from "@/components/grins/canvas";

type Rect = { x: number; y: number; dw: number; dh: number };

/** A photo is "contained" when its whole rectangle sits inside the frame. */
function expectContained(rect: Rect, W: number, H: number) {
  expect(rect.x).toBeGreaterThanOrEqual(-0.5);
  expect(rect.y).toBeGreaterThanOrEqual(-0.5);
  expect(rect.x + rect.dw).toBeLessThanOrEqual(W + 0.5);
  expect(rect.y + rect.dh).toBeLessThanOrEqual(H + 0.5);
}

/**
 * Whatever the zoom and the pan: an axis where the photo is smaller than the
 * frame stays centred, an axis where it is larger can be panned but never
 * reveals an empty band.
 */
function expectNoGap(rect: Rect, W: number, H: number) {
  if (rect.dw <= W + 0.5) {
    expect(rect.x).toBeCloseTo((W - rect.dw) / 2, 0);
  } else {
    expect(rect.x).toBeLessThanOrEqual(0.5);
    expect(rect.x + rect.dw).toBeGreaterThanOrEqual(W - 0.5);
  }

  if (rect.dh <= H + 0.5) {
    expect(rect.y).toBeCloseTo((H - rect.dh) / 2, 0);
  } else {
    expect(rect.y).toBeLessThanOrEqual(0.5);
    expect(rect.y + rect.dh).toBeGreaterThanOrEqual(H - 0.5);
  }
}

describe("Grin canvas fit", () => {
  const { W, H } = frameSize(9 / 16);

  it("keeps a wide landscape photo entirely inside the 9:16 frame", () => {
    const rect = fitRect(4000, 2000, W, H);

    expectContained(rect, W, H);
    // Scaled to fit, not to fill: it touches the width and leaves vertical bars.
    expect(rect.dw).toBeCloseTo(W, 0);
    expect(rect.dh).toBeLessThan(H);
  });

  it("keeps a tall portrait photo entirely inside the 9:16 frame", () => {
    const rect = fitRect(1500, 4000, W, H);

    expectContained(rect, W, H);
    expect(rect.dh).toBeCloseTo(H, 0);
    expect(rect.dw).toBeLessThan(W);
  });

  it("keeps a square photo entirely inside the 1:1 frame", () => {
    const { W: S, H: SH } = frameSize(1);
    const rect = fitRect(900, 900, S, SH);

    expectContained(rect, S, SH);
    expect(rect.dw).toBeCloseTo(S, 0);
    expect(rect.dh).toBeCloseTo(S, 0);
  });

  it("never lets the pan drag the photo out of the frame at zoom 1", () => {
    for (const pan of [{ x: -1, y: -1 }, { x: 1, y: 1 }, { x: 1, y: -1 }, { x: -1, y: 1 }]) {
      expectContained(fitRect(4000, 2000, W, H, 1, pan), W, H);
    }
  });

  it("keeps the photo centred and gap-free at every zoom and pan extreme", () => {
    for (const zoom of [1, 1.5, 2, 3]) {
      for (const pan of [{ x: -1, y: -1 }, { x: 1, y: 1 }, { x: 1, y: -1 }, { x: -1, y: 1 }]) {
        expectNoGap(fitRect(4000, 2000, W, H, zoom, pan), W, H);
        expectNoGap(fitRect(1500, 4000, W, H, zoom, pan), W, H);
      }
    }
  });

  it("keeps the original ratio frame wider than tall for a landscape photo", () => {
    const { W: LW, H: LH } = frameSize(4000 / 2000);

    expect(LW).toBeGreaterThan(LH);
    expectContained(fitRect(4000, 2000, LW, LH), LW, LH);
  });
});
