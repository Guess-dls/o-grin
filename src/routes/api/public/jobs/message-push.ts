import { createFileRoute } from "@tanstack/react-router";
import { authenticateCronRequest } from "@/integrations/supabase/cron-auth";
import { isPushEndpoint } from "@/lib/notification-policy";

async function handleMessagePush(request: Request) {
  const failure = await authenticateCronRequest(request);
  if (failure) return failure;
  const seed = process.env["WEB_PUSH_SIGNING_SEED"];
  const { supabaseAdmin } = await import("@/integrations/supabase/client.server");
  let webPushFailed = false;
  let sent = 0;
  if (seed) {
    const { data: jobs, error } = await supabaseAdmin.rpc("claim_badge_push");
    if (error) {
      webPushFailed = true;
      console.error("Web Push queue unavailable");
    } else {
      const { derivePushKeys } = await import("@/lib/push-keys");
      const { buildPushPayload } = await import("@block65/webcrypto-web-push");
      const keys = await derivePushKeys(seed);
      await Promise.all(
        (jobs ?? []).map(async (job) => {
          if (!isPushEndpoint(job.endpoint)) {
            const { error: deleteError } = await supabaseAdmin
              .from("push_subscriptions")
              .delete()
              .eq("id", job.subscription_id);
            if (deleteError) {
              webPushFailed = true;
              console.error("Invalid Web Push subscription cleanup failed");
            }
            return;
          }
          try {
            const payload = await buildPushPayload(
              {
                data: {
                  conversationId: job.conversation_id,
                  userId: job.user_id,
                  revision: job.revision,
                  total: Number(job.total),
                  sound: job.sound,
                  vibration: job.vibration,
                },
                options: { ttl: 120, urgency: "high", topic: "ogrin-unread" },
              },
              {
                endpoint: job.endpoint,
                expirationTime: null,
                keys: { auth: job.auth, p256dh: job.p256dh },
              },
              keys,
            );
            const response = await fetch(job.endpoint, {
              ...payload,
              redirect: "error",
              signal: AbortSignal.timeout(4000),
            });
            if (response.status === 404 || response.status === 410) {
              const { error: deleteError } = await supabaseAdmin
                .from("push_subscriptions")
                .delete()
                .eq("id", job.subscription_id);
              if (deleteError) {
                webPushFailed = true;
                console.error("Expired Web Push subscription cleanup failed");
              }
            } else if (response.ok) {
              const { error: revisionError } = await supabaseAdmin
                .from("push_subscriptions")
                .update({ badge_revision: Number(job.revision) })
                .eq("id", job.subscription_id)
                .lt("badge_revision", Number(job.revision));
              // Consume the legacy compatibility queue without sending a second alert.
              const { error: compatibilityError } = await supabaseAdmin
                .from("push_deliveries")
                .update({ delivered_at: new Date().toISOString() })
                .eq("subscription_id", job.subscription_id)
                .is("delivered_at", null);
              if (revisionError || compatibilityError) {
                webPushFailed = true;
                console.error("Web Push delivery acknowledgement failed");
              } else {
                sent++;
              }
            } else {
              webPushFailed = true;
              console.error("Web Push provider returned an unsuccessful status");
            }
          } catch {
            webPushFailed = true;
            console.error("Message push delivery failed");
          }
        }),
      );
    }
  } else {
    webPushFailed = true;
    console.error("Web Push signing configuration is missing");
  }

  return Response.json(
    { sent },
    { status: webPushFailed ? 503 : 200, headers: { "Cache-Control": "no-store" } },
  );
}

export const Route = createFileRoute("/api/public/jobs/message-push")({
  staticData: { sitemap: false },
  server: {
    handlers: {
      GET: ({ request }) => handleMessagePush(request),
      POST: ({ request }) => handleMessagePush(request),
    },
  },
});