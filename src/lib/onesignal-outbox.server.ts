import { z } from "zod";
import { ONESIGNAL_APP_ID } from "./onesignal-config";
import { getOutboxWorkerFingerprint } from "./outbox-worker-auth.server";

const deliverySchema = z.object({
  delivery_id: z.string().uuid(),
  lease_token: z.string().uuid(),
  message_id: z.string().uuid(),
  recipient_id: z.string().uuid(),
  conversation_id: z.string().uuid(),
  notification_body: z.string().max(120),
  eligible: z.boolean(),
});
const deliveriesSchema = z.array(deliverySchema);
type Delivery = z.infer<typeof deliverySchema>;
type Result = "sent" | "retry" | "failed" | "skipped";

function parseRetryAfterSeconds(value: string | null) {
  if (!value) return null;
  if (/^\d+$/.test(value)) {
    const seconds = Number(value);
    return Number.isFinite(seconds) ? Math.min(3600, seconds) : 3600;
  }

  const timestamp = Date.parse(value);
  if (!Number.isFinite(timestamp)) return null;
  return Math.min(3600, Math.max(1, Math.ceil((timestamp - Date.now()) / 1000)));
}

async function callOutboxRpc(
  name:
    | "claim_outbox_notifications"
    | "complete_outbox_notification"
    | "prune_onesignal_outbox_notifications",
  args: Record<string, unknown> = {},
) {
  const supabaseUrl = process.env["SUPABASE_URL"];
  const serviceRoleKey = process.env["SUPABASE_SERVICE_ROLE_KEY"];
  if (!supabaseUrl || !serviceRoleKey) {
    throw new Error("OneSignal outbox backend configuration is missing");
  }

  const headers = new Headers({
    apikey: serviceRoleKey,
    Authorization: `Bearer ${serviceRoleKey}`,
    "Content-Type": "application/json",
  });
  if (
    (serviceRoleKey.startsWith("sb_publishable_") || serviceRoleKey.startsWith("sb_secret_")) &&
    headers.get("Authorization") === `Bearer ${serviceRoleKey}`
  ) {
    headers.delete("Authorization");
  }

  const response = await fetch(new URL(`/rest/v1/rpc/${name}`, supabaseUrl), {
    method: "POST",
    headers,
    body: JSON.stringify(args),
    signal: AbortSignal.timeout(8_000),
  });
  if (!response.ok) {
    throw new Error(`OneSignal outbox RPC failed (${response.status})`);
  }
  return response;
}

async function completeDelivery(
  delivery: Delivery,
  workerFingerprint: string,
  result: Result,
  httpStatus: number | null,
  retryAfterSeconds: number | null,
) {
  await callOutboxRpc("complete_outbox_notification", {
    _worker_secret_fingerprint: workerFingerprint,
    _delivery_id: delivery.delivery_id,
    _lease_token: delivery.lease_token,
    _result: result,
    _http_status: httpStatus,
    _retry_after_seconds: retryAfterSeconds,
  });
}

async function sendDelivery(
  delivery: Delivery,
  apiKey: string,
): Promise<{
  result: Result;
  httpStatus: number | null;
  retryAfterSeconds: number | null;
}> {
  if (!delivery.eligible) {
    return { result: "skipped", httpStatus: null, retryAfterSeconds: null };
  }

  try {
    const response = await fetch("https://api.onesignal.com/notifications", {
      method: "POST",
      headers: {
        Authorization: `Key ${apiKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        app_id: ONESIGNAL_APP_ID,
        idempotency_key: delivery.delivery_id,
        include_aliases: { external_id: [delivery.recipient_id] },
        target_channel: "push",
        isAndroid: true,
        headings: { en: "O'Grin", fr: "O'Grin" },
        contents: {
          en: delivery.notification_body,
          fr: delivery.notification_body,
        },
        data: { conversationId: delivery.conversation_id },
      }),
      redirect: "error",
      signal: AbortSignal.timeout(10_000),
    });

    if (response.status === 408 || response.status === 429 || response.status >= 500) {
      return {
        result: "retry",
        httpStatus: response.status,
        retryAfterSeconds: parseRetryAfterSeconds(response.headers.get("Retry-After")),
      };
    }
    if (!response.ok) {
      return {
        result: "failed",
        httpStatus: response.status,
        retryAfterSeconds: null,
      };
    }

    const payload: unknown = await response.json();
    const id =
      typeof payload === "object" && payload !== null && "id" in payload ? payload.id : undefined;
    const errors =
      typeof payload === "object" && payload !== null && "errors" in payload
        ? payload.errors
        : undefined;
    if (typeof id === "string" && id.length > 0 && !errors) {
      return { result: "sent", httpStatus: response.status, retryAfterSeconds: null };
    }
    return {
      result: "retry",
      httpStatus: response.status,
      retryAfterSeconds: null,
    };
  } catch {
    console.warn("OneSignal delivery outcome is ambiguous; retry scheduled");
    return { result: "retry", httpStatus: null, retryAfterSeconds: null };
  }
}

export async function processOneSignalOutbox(workerSecret: string, apiKey: string) {
  const workerFingerprint = getOutboxWorkerFingerprint(workerSecret);
  await callOutboxRpc("prune_onesignal_outbox_notifications");
  const response = await callOutboxRpc("claim_outbox_notifications", {
    _worker_secret_fingerprint: workerFingerprint,
  });
  const deliveries = deliveriesSchema.parse(await response.json());
  const totals = { sent: 0, skipped: 0, retried: 0, failed: 0 };
  const seen = new Set<string>();
  const uniqueDeliveries: Delivery[] = [];
  const duplicateDeliveries: Delivery[] = [];
  for (const delivery of deliveries) {
    const key = `${delivery.message_id}:${delivery.recipient_id}`;
    if (seen.has(key)) {
      duplicateDeliveries.push(delivery);
      continue;
    }
    seen.add(key);
    uniqueDeliveries.push(delivery);
  }

  await Promise.all(
    duplicateDeliveries.map(async (delivery) => {
      try {
        await completeDelivery(delivery, workerFingerprint, "skipped", null, null);
        totals.skipped += 1;
      } catch {
        totals.failed += 1;
        console.error("Duplicate OneSignal delivery acknowledgement failed");
      }
    }),
  );

  await Promise.all(
    uniqueDeliveries.map(async (delivery) => {
      const { result, httpStatus, retryAfterSeconds } = await sendDelivery(delivery, apiKey);
      try {
        await completeDelivery(delivery, workerFingerprint, result, httpStatus, retryAfterSeconds);
        if (result === "sent") totals.sent += 1;
        else if (result === "skipped") totals.skipped += 1;
        else if (result === "retry") totals.retried += 1;
        else totals.failed += 1;
      } catch {
        totals.failed += 1;
        console.error("OneSignal delivery acknowledgement failed");
      }
    }),
  );

  return totals;
}
