import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";

/**
 * The app must always ship a real favicon derived from the official logo:
 * a multi-size .ico (clients that ignore <link>) plus a 64px PNG, both referenced
 * from the root route head.
 */

function icoSizes(buffer: Buffer) {
  expect(buffer.readUInt16LE(0)).toBe(0); // reserved
  expect(buffer.readUInt16LE(2)).toBe(1); // type: icon
  const count = buffer.readUInt16LE(4);
  const sizes: number[] = [];
  for (let i = 0; i < count; i += 1) {
    const entry = 6 + i * 16;
    const width = buffer.readUInt8(entry) || 256;
    const height = buffer.readUInt8(entry + 1) || 256;
    sizes.push(width === height ? width : -1);
  }
  return sizes;
}

function pngSize(buffer: Buffer) {
  expect(buffer.subarray(0, 8).toString("hex")).toBe("89504e470d0a1a0a");
  return { width: buffer.readUInt32BE(16), height: buffer.readUInt32BE(20) };
}

describe("favicon", () => {
  const ico = readFileSync(join(process.cwd(), "public/favicon.ico"));
  const png = readFileSync(join(process.cwd(), "public/favicon.png"));
  const rootRoute = readFileSync(join(process.cwd(), "src/routes/__root.tsx"), "utf8");

  it("ships an .ico with square frames covering 16, 24, 32 and 48 px", () => {
    expect(icoSizes(ico).sort((a, b) => a - b)).toEqual([16, 24, 32, 48]);
  });  it("ships a 64x64 PNG", () => {
    expect(pngSize(png)).toEqual({ width: 64, height: 64 });
  });

  it("references both files from the root route head", () => {
    expect(rootRoute).toContain('href: "/favicon.ico"');
    expect(rootRoute).toContain('href: "/favicon.png"');
  });
});
