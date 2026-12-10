import { afterEach, describe, expect, it, vi } from "vitest";
import { processOneSignalOutbox } from "@/lib/onesignal-outbox.server";

const delivery = {
  delivery_id: "8a809cb8-cfe9-4cb0-922a-4b6a5ff5a90a",
  lease_token: "7d979ec6-268a-4a2c-a398-d2eab5d8a82f",
  message_id: "a40ee035-1268-4cba-b626-ddbb6dbb63c5",
  recipient_id: "66729b22-6b13-4023-95fd-52b70a98c26e",
  conversation_id: "d3c86e10-3d3f-4e8d-a5a2-f8140b684e8e",
  notification_body: "Nouveau message",
  eligible: true,
};

function stubBackend(
  sendResponse: () => Response | Promise<Response> = () =>
    Response.json({ id: "onesignal-message" }),
) {
  vi.stubEnv("SUPABASE_URL", "https://example.supabase.co");
  vi.stubEnv("SUPABASE_SERVICE_ROLE_KEY", "test-service-role-key");
  const calls: Array<{ url: string; init?: RequestInit }> = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      calls.push(init ? { url, init } : { url });
      if (url.includes("/prune_onesignal_outbox_notifications")) {
        return new Response(null, { status: 204 });
      }
      if (url.includes("/claim_outbox_notifications")) {
        return Response.json([delivery]);
      }
      if (url === "https://api.onesignal.com/notifications") {
        return sendResponse();
      }
      if (url.includes("/complete_outbox_notification")) {
        return new Response(null, { status: 204 });
      }
      throw new Error(`Unexpected request ${url}`);
    }),
  );
  return calls;
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe("OneSignal outbox worker", () => {
  it("targets the Supabase external ID and reuses the delivery ID for retries", async () => {
    const calls = stubBackend();

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");

    const send = calls.find((call) => call.url === "https://api.onesignal.com/notifications");
    const request = JSON.parse(String(send?.init?.body)) as {
      idempotency_key: string;
      include_aliases: { external_id: string[] };
      data: { conversationId: string };
      isAndroid: boolean;
    };
    const complete = calls.find((call) => call.url.includes("/complete_outbox_notification"));
    const completeBody = JSON.parse(String(complete?.init?.body)) as {
      _worker_secret_fingerprint: string;
      _delivery_id: string;
      _lease_token: string;
    };

    expect(totals).toEqual({ sent: 1, skipped: 0, retried: 0, failed: 0 });
    expect(request.idempotency_key).toBe(delivery.delivery_id);
    expect(request.include_aliases.external_id).toEqual([delivery.recipient_id]);
    expect(request.data.conversationId).toBe(delivery.conversation_id);
    expect(request.isAndroid).toBe(true);
    expect(send?.init?.headers).toMatchObject({
      Authorization: "Key test-onesignal-key",
    });
    expect(completeBody._worker_secret_fingerprint).toMatch(/^[0-9a-f]{64}$/);
    expect(completeBody._worker_secret_fingerprint).not.toBe("worker-secret");
    expect(completeBody).toMatchObject({
      _delivery_id: delivery.delivery_id,
      _lease_token: delivery.lease_token,
    });
  });

  it("does not call OneSignal when the RPC marks the delivery ineligible", async () => {
    vi.stubEnv("SUPABASE_URL", "https://example.supabase.co");
    vi.stubEnv("SUPABASE_SERVICE_ROLE_KEY", "test-service-role-key");
    const calls: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        calls.push(url);
        if (url.includes("/prune_onesignal_outbox_notifications")) {
          return new Response(null, { status: 204 });
        }
        if (url.includes("/claim_outbox_notifications")) {
          return Response.json([{ ...delivery, eligible: false }]);
        }
        if (url.includes("/complete_outbox_notification")) {
          return new Response(null, { status: 204 });
        }
        throw new Error(`Unexpected request ${url}`);
      }),
    );

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");

    expect(totals.skipped).toBe(1);
    expect(calls).not.toContain("https://api.onesignal.com/notifications");
  });

  it("retries an ambiguous transport failure with the same idempotency key", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const calls = stubBackend(() => {
      throw new TypeError("network timeout");
    });

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");
    const complete = calls.find((call) => call.url.includes("/complete_outbox_notification"));

    expect(totals.retried).toBe(1);
    expect(JSON.parse(String(complete?.init?.body))).toMatchObject({
      _delivery_id: delivery.delivery_id,
      _lease_token: delivery.lease_token,
      _result: "retry",
      _http_status: null,
      _retry_after_seconds: null,
    });
  });

  it("honors Retry-After and keeps the existing delivery ID", async () => {
    const calls = stubBackend(
      () =>
        new Response(null, {
          status: 429,
          headers: { "Retry-After": "120" },
        }),
    );

    await processOneSignalOutbox("worker-secret", "test-onesignal-key");

    const complete = calls.find((call) => call.url.includes("/complete_outbox_notification"));
    expect(JSON.parse(String(complete?.init?.body))).toMatchObject({
      _delivery_id: delivery.delivery_id,
      _result: "retry",
      _http_status: 429,
      _retry_after_seconds: 120,
    });
  });

  it("treats an ambiguous successful response as retryable", async () => {
    const calls = stubBackend(() => Response.json({ errors: ["unknown"] }));

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");
    const complete = calls.find((call) => call.url.includes("/complete_outbox_notification"));

    expect(totals.retried).toBe(1);
    expect(JSON.parse(String(complete?.init?.body))).toMatchObject({
      _delivery_id: delivery.delivery_id,
      _result: "retry",
      _http_status: 200,
    });
  });

  it("uses the same idempotency key for duplicate attempts", async () => {
    const calls = stubBackend();

    await processOneSignalOutbox("worker-secret", "test-onesignal-key");
    await processOneSignalOutbox("worker-secret", "test-onesignal-key");

    const sendRequests = calls
      .filter((call) => call.url === "https://api.onesignal.com/notifications")
      .map((call) => JSON.parse(String(call.init?.body)) as { idempotency_key: string });

    expect(sendRequests).toHaveLength(2);
    expect(sendRequests[0]?.idempotency_key).toBe(delivery.delivery_id);
    expect(sendRequests[1]?.idempotency_key).toBe(delivery.delivery_id);
  });

  it("sends once for duplicate device deliveries of the same message and recipient", async () => {
    vi.stubEnv("SUPABASE_URL", "https://example.supabase.co");
    vi.stubEnv("SUPABASE_SERVICE_ROLE_KEY", "test-service-role-key");
    const duplicate = {
      ...delivery,
      delivery_id: "b349c2f1-2ac3-4ee9-a63d-a2478b164c42",
      lease_token: "b347ffb4-5cc5-4885-8541-8f0c1bf12d95",
    };
    const calls: Array<{ url: string; init?: RequestInit }> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        calls.push(init ? { url, init } : { url });
        if (url.includes("/prune_onesignal_outbox_notifications")) {
          return new Response(null, { status: 204 });
        }
        if (url.includes("/claim_outbox_notifications")) {
          return Response.json([delivery, duplicate]);
        }
        if (url === "https://api.onesignal.com/notifications") {
          return Response.json({ id: "onesignal-message" });
        }
        if (url.includes("/complete_outbox_notification")) {
          return new Response(null, { status: 204 });
        }
        throw new Error(`Unexpected request ${url}`);
      }),
    );

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");
    const sends = calls.filter(
      (call) => call.url === "https://api.onesignal.com/notifications",
    );

    expect(totals).toEqual({ sent: 1, skipped: 1, retried: 0, failed: 0 });
    expect(sends).toHaveLength(1);
  });

  it("does not merge two different messages for the same recipient", async () => {
    vi.stubEnv("SUPABASE_URL", "https://example.supabase.co");
    vi.stubEnv("SUPABASE_SERVICE_ROLE_KEY", "test-service-role-key");
    const secondMessage = {
      ...delivery,
      delivery_id: "d1be8a72-3596-43ca-9bbc-a3c98220a470",
      lease_token: "f4b53983-4c20-4aa9-a88a-e5f6ce9bcf90",
      message_id: "912ec70d-cf3d-4e16-90e9-20be79433d68",
    };
    const calls: Array<{ url: string; init?: RequestInit }> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        calls.push(init ? { url, init } : { url });
        if (url.includes("/prune_onesignal_outbox_notifications")) {
          return new Response(null, { status: 204 });
        }
        if (url.includes("/claim_outbox_notifications")) {
          return Response.json([delivery, secondMessage]);
        }
        if (url === "https://api.onesignal.com/notifications") {
          return Response.json({ id: "onesignal-message" });
        }
        if (url.includes("/complete_outbox_notification")) {
          return new Response(null, { status: 204 });
        }
        throw new Error(`Unexpected request ${url}`);
      }),
    );

    const totals = await processOneSignalOutbox("worker-secret", "test-onesignal-key");
    const sends = calls.filter(
      (call) => call.url === "https://api.onesignal.com/notifications",
    );

    expect(totals).toEqual({ sent: 2, skipped: 0, retried: 0, failed: 0 });
    expect(sends).toHaveLength(2);
  });
});
