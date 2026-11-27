import { z } from "zod";

// Restrict network egress to browser push services, never caller-supplied hosts.
export function isPushEndpoint(value: string) {
  try {
    const url = new URL(value);
    if (url.protocol !== "https:" || url.username || url.password || url.port || url.hash) return false;
    return url.hostname === "fcm.googleapis.com"
      || url.hostname === "web.push.apple.com"
      || url.hostname === "updates.push.services.mozilla.com"
      || url.hostname === "push.services.mozilla.com"
      || url.hostname.endsWith(".notify.windows.com");
  } catch { return false; }
}

export const pushSubscriptionSchema = z.object({
  endpoint: z.string().max(2048).refine(isPushEndpoint, "Service de notifications non reconnu"),
  keys: z.object({
    p256dh: z.string().regex(/^[A-Za-z0-9_-]{87}={0,1}$/),
    auth: z.string().regex(/^[A-Za-z0-9_-]{22}={0,2}$/),
  }),
});

export function badgeLabel(count: number) {
  return count > 99 ? "99+" : String(Math.max(0, count));
}

export function notificationBody(previews: boolean, body: string) {
  return previews && body ? body.slice(0, 120) : "Nouveau message";
}