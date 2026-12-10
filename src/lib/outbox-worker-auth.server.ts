import { createHash, timingSafeEqual } from "node:crypto";

function digest(value: string) {
  return createHash("sha256").update(value, "utf8").digest();
}

export function getOutboxWorkerFingerprint(secret: string) {
  return digest(secret).toString("hex");
}

export function authenticateOutboxWorkerRequest(request: Request): Response | null {
  const secret = process.env["OGRIN_OUTBOX_WORKER_SECRET"];
  if (!secret) {
    return new Response("Worker configuration error", { status: 500 });
  }

  const match = /^Bearer ([^\s,]+)$/.exec(request.headers.get("authorization") ?? "");
  const token = match?.[1];
  if (!token) return new Response("Unauthorized", { status: 401 });

  const provided = digest(token);
  const expected = digest(secret);
  if (provided.length !== expected.length || !timingSafeEqual(provided, expected)) {
    return new Response("Unauthorized", { status: 401 });
  }

  return null;
}
