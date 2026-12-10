import { webcrypto } from "node:crypto";
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { createOneSignalIdentityJwt } from "@/lib/onesignal-identity.server";

const serverFnHarness = vi.hoisted(() => ({
  handler: undefined as ((...args: never[]) => unknown) | undefined,
}));

vi.mock("@tanstack/react-start", () => ({
  createServerFn: () => ({
    middleware: () => ({
      handler: (handler: (...args: never[]) => unknown) => {
        serverFnHarness.handler = handler;
        return handler;
      },
    }),
  }),
}));

vi.mock("@/integrations/supabase/auth-middleware", () => ({
  requireSupabaseAuth: {},
}));

const originalCrypto = globalThis.crypto;

beforeAll(() => {
  vi.stubGlobal("crypto", webcrypto);
});

afterAll(() => {
  vi.stubGlobal("crypto", originalCrypto);
});

afterEach(() => {
  vi.unstubAllEnvs();
});

describe("OneSignal identity JWT", () => {
  it("signs a short-lived ES256 token bound to the supplied Supabase identity", async () => {
    const pair = await webcrypto.subtle.generateKey(
      { name: "ECDSA", namedCurve: "P-256" },
      true,
      ["sign", "verify"],
    );
    const privateDer = await webcrypto.subtle.exportKey("pkcs8", pair.privateKey);
    const privateKey = `-----BEGIN PRIVATE KEY-----\n${Buffer.from(privateDer).toString("base64")}\n-----END PRIVATE KEY-----`;
    const now = 1_800_000_000;
    const token = await createOneSignalIdentityJwt(
      "authenticated-user",
      privateKey,
      "onesignal-app",
      now,
    );
    const [headerPart, payloadPart, signaturePart] = token.split(".");
    if (!headerPart || !payloadPart || !signaturePart) {
      throw new Error("Malformed test JWT");
    }
    const decode = (part: string) =>
      JSON.parse(Buffer.from(part, "base64url").toString("utf8")) as Record<string, unknown>;
    const header = decode(headerPart);
    const payload = decode(payloadPart);
    const identity = payload["identity"] as { external_id: string };
    const publicDer = await webcrypto.subtle.exportKey("raw", pair.publicKey);
    const publicKey = await webcrypto.subtle.importKey(
      "raw",
      publicDer,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"],
    );
    const verified = await webcrypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      publicKey,
      Buffer.from(signaturePart, "base64url"),
      Buffer.from(`${headerPart}.${payloadPart}`),
    );

    expect(header).toMatchObject({ alg: "ES256", typ: "JWT" });
    expect(payload).toMatchObject({
      iss: "onesignal-app",
      exp: now + 600,
      identity: { external_id: "authenticated-user" },
    });
    expect(verified).toBe(true);
  });

  it("rejects a key that is not PKCS#8 PEM", async () => {
    await expect(
      createOneSignalIdentityJwt("user", "not-a-private-key", "app"),
    ).rejects.toThrow("PKCS#8 PEM");
  });

  it("binds the endpoint token to the authenticated context, not client-supplied data", async () => {
    const pair = await webcrypto.subtle.generateKey(
      { name: "ECDSA", namedCurve: "P-256" },
      true,
      ["sign", "verify"],
    );
    const privateDer = await webcrypto.subtle.exportKey("pkcs8", pair.privateKey);
    const privateKey = `-----BEGIN PRIVATE KEY-----\n${Buffer.from(privateDer).toString("base64")}\n-----END PRIVATE KEY-----`;
    vi.stubEnv("ONESIGNAL_IDENTITY_VERIFICATION_SECRET", privateKey);
    const { getOneSignalIdentity } = await import("@/lib/onesignal-identity.functions");
    const rpc = vi.fn(async () => ({ data: true, error: null }));

    const handler = serverFnHarness.handler;
    if (!handler) throw new Error("Identity server function handler was not registered");
    expect(getOneSignalIdentity).toBe(handler);
    const result = await handler({
      context: { userId: "authenticated-user", supabase: { rpc } },
      data: { externalId: "attacker-selected-user" },
    } as never) as { externalId: string; jwt: string };
    const payloadPart = result.jwt.split(".")[1];
    if (!payloadPart) throw new Error("Malformed identity JWT");
    const payload = JSON.parse(
      Buffer.from(payloadPart, "base64url").toString("utf8"),
    ) as { identity: { external_id: string } };

    expect(rpc).toHaveBeenCalledWith("settings_assurance_ok");
    expect(result.externalId).toBe("authenticated-user");
    expect(payload.identity.external_id).toBe("authenticated-user");
    expect(result.externalId).not.toBe("attacker-selected-user");
  });
});
