import { createFileRoute } from "@tanstack/react-router";
import { authenticateCronRequest } from "@/integrations/supabase/cron-auth";
import { isPushEndpoint } from "@/lib/notification-policy";

export const Route = createFileRoute("/api/public/jobs/message-push")({
  staticData: { sitemap: false },
  server: { handlers: { POST: async ({ request }) => {
    const failure = await authenticateCronRequest(request);
    if (failure) return failure;
    const seed = process.env['WEB_PUSH_SIGNING_SEED'];
    if (!seed) return new Response("Notifications unavailable", { status: 503 });
    const { supabaseAdmin } = await import("@/integrations/supabase/client.server");
    const { data: jobs, error } = await supabaseAdmin.rpc("claim_badge_push");
    if (error) return new Response("Queue unavailable", { status: 503 });
    const { derivePushKeys } = await import("@/lib/push-keys");
    const { buildPushPayload } = await import("@block65/webcrypto-web-push");
    const keys = await derivePushKeys(seed);
    let sent = 0;
    await Promise.all((jobs ?? []).map(async (job) => {
      if (!isPushEndpoint(job.endpoint)) {
        await supabaseAdmin.from("push_subscriptions").delete().eq("id", job.subscription_id);
        return;
      }
      try {
        const payload = await buildPushPayload({ data: {
          conversationId: job.conversation_id,
          userId: job.user_id, revision: job.revision, total: Number(job.total),
          sound: job.sound, vibration: job.vibration,
        }, options: { ttl: 120, urgency: "high", topic: "ogrin-unread" } }, {
          endpoint: job.endpoint, expirationTime: null, keys: { auth: job.auth, p256dh: job.p256dh },
        }, keys);
        const response = await fetch(job.endpoint, { ...payload, redirect: "error", signal: AbortSignal.timeout(4000) });
        if (response.status === 404 || response.status === 410) {
          await supabaseAdmin.from("push_subscriptions").delete().eq("id", job.subscription_id);
        } else if (response.ok) {
          await supabaseAdmin.from("push_subscriptions").update({ badge_revision: Number(job.revision) })
            .eq("id", job.subscription_id).lt("badge_revision", Number(job.revision));
          // Consume the legacy compatibility queue without sending a second alert.
          await supabaseAdmin.from("push_deliveries").update({ delivered_at: new Date().toISOString() })
            .eq("subscription_id", job.subscription_id).is("delivered_at", null);
          sent++;
        }
      } catch { console.error("Message push delivery failed"); }
    }));
    return Response.json({ sent });
  } } },
});