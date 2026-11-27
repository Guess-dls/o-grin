import { p256 } from "@noble/curves/nist.js";

const encode = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes))
  .replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");

// Caller supplies the managed secret inside a server-only boundary.
export async function derivePushKeys(seed: string) {
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(seed)));
  const scalar = BigInt(`0x${Array.from(digest, (b) => b.toString(16).padStart(2, "0")).join("")}`);
  const order = p256.Point.Fn.ORDER;
  const hex = ((scalar % (order - 1n)) + 1n).toString(16).padStart(64, "0");
  const privateBytes = Uint8Array.from(hex.match(/.{2}/g) ?? [], (v) => parseInt(v, 16));
  return { publicKey: encode(p256.getPublicKey(privateBytes, false)), privateKey: encode(privateBytes), subject: "https://o-grin.lovable.app" };
}