import { describe, expect, it } from "vitest";
import { badgeLabel, isPushEndpoint, notificationBody, pushSubscriptionSchema } from "@/lib/notification-policy";

describe("notifications privées", () => {
  it("accepte uniquement les véritables services push", () => {
    expect(isPushEndpoint("https://fcm.googleapis.com/fcm/send/test")).toBe(true);
    expect(isPushEndpoint("https://web.push.apple.com/test")).toBe(true);
    expect(isPushEndpoint("https://updates.push.services.mozilla.com/wpush/v2/test")).toBe(true);
    expect(isPushEndpoint("https://wns2.notify.windows.com/test")).toBe(true);
    expect(isPushEndpoint("https://fcm.googleapis.com.evil.test/push")).toBe(false);
    expect(isPushEndpoint("https://127.0.0.1/push")).toBe(false);
    expect(isPushEndpoint("http://fcm.googleapis.com/push")).toBe(false);
    expect(isPushEndpoint("https://fcm.googleapis.com:4433/push")).toBe(false);
  });
  it("rejette les abonnements malformés avant leur enregistrement", () => {
    expect(pushSubscriptionSchema.safeParse({ endpoint: "https://fcm.googleapis.com/test", keys: { auth: "bad", p256dh: "bad" } }).success).toBe(false);
  });
  it("masque le texte si les aperçus sont désactivés", () => {
    expect(notificationBody(false, "Message privé")).toBe("Nouveau message");
    expect(notificationBody(true, "Salut")).toBe("Salut");
  });
  it("plafonne le compteur visible sans changer le compteur réel", () => {
    expect(badgeLabel(2)).toBe("2");
    expect(badgeLabel(100)).toBe("99+");
  });
});