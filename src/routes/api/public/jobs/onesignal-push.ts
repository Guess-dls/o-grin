import { createFileRoute } from "@tanstack/react-router";
import { authenticateOutboxWorkerRequest } from "@/lib/outbox-worker-auth.server";

async function handleOneSignalPush(request: Request) {
  const failure = authenticateOutboxWorkerRequest(request);
  if (failure) return failure;

  const workerSecret = process.env["OGRIN_OUTBOX_WORKER_SECRET"];
  const apiKey = process.env["ONESIGNAL_REST_API_KEY"];
  if (!workerSecret || !apiKey) {
    return Response.json({ error: "OneSignal worker configuration is missing" }, { status: 500 });
  }

  try {
    const { processOneSignalOutbox } = await import("@/lib/onesignal-outbox.server");
    const result = await processOneSignalOutbox(workerSecret, apiKey);
    return Response.json(result, {
      status: result.retried > 0 ? 503 : 200,
      headers: { "Cache-Control": "no-store" },
    });
  } catch {
    console.error("OneSignal outbox worker failed");
    return Response.json({ error: "OneSignal outbox worker failed" }, { status: 500 });
  }
}

export const Route = createFileRoute("/api/public/jobs/onesignal-push")({
  staticData: { sitemap: false },
  server: {
    handlers: {
      GET: ({ request }) => handleOneSignalPush(request),
      POST: ({ request }) => handleOneSignalPush(request),
    },
  },
});
