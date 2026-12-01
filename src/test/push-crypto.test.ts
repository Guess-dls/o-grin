// @vitest-environment node
import { describe, expect, it } from "vitest";
import { derivePushKeys } from "@/lib/push-keys";
import { buildPushPayload } from "@block65/webcrypto-web-push";

describe("signature et chiffrement push", () => {
  it("produit une clé publique stable sans dépendance au runtime Node", async () => {
    const a = await derivePushKeys("test-only-seed-never-used-in-production");
    const b = await derivePushKeys("test-only-seed-never-used-in-production");
    expect(a.publicKey).toBe(b.publicKey);
    expect(a.publicKey).toHaveLength(87);
    expect(a.privateKey).toHaveLength(43);
    const changed = await derivePushKeys("different-test-seed");
    expect(a.publicKey).not.toBe(changed.publicKey);
  });
  it("chiffre le message et signe une requête acceptée par le protocole Web Push", async () => {
    const vapid = await derivePushKeys("test-only-seed-never-used-in-production");
    const recipient = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
    const raw = await crypto.subtle.exportKey("raw", recipient.publicKey);
    const encode = (bytes: Uint8Array) => Buffer.from(bytes).toString("base64url");
    const payload = await buildPushPayload({ data: { body: "Confidentiel" }, options: { ttl: 120 } }, {
      endpoint: "https://fcm.googleapis.com/test", expirationTime: null,
      keys: { p256dh: encode(new Uint8Array(raw)), auth: encode(crypto.getRandomValues(new Uint8Array(16))) },
    }, vapid);
    const headers = new Headers(payload.headers);
    expect(headers.get("content-encoding")).toBe("aes128gcm");
    expect(headers.get("authorization")).toMatch(/^vapid t=/);
    expect(Buffer.from(payload.body).includes(Buffer.from("Confidentiel"))).toBe(false);
    expect(payload.method).toBe("post");
  });
});