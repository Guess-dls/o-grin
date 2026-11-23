import { describe, expect, it } from "vitest";
import {
  activeGrinGroups,
  cacheableMessages,
  mergeQueuedMessages,
  offlineMediaKey,
  offlineSnapshotKey,
  pendingTextMessages,
} from "@/lib/offline-store";
import { isOfflineAppPath } from "@/lib/pwa-policy";

describe("private offline storage", () => {
  it("scopes snapshots and media to the account", () => {
    expect(offlineSnapshotKey("user-a", "chat", "42")).toBe("user-a:chat:42");
    expect(offlineSnapshotKey("user-b", "chat", "42")).not.toBe(offlineSnapshotKey("user-a", "chat", "42"));
    expect(offlineMediaKey("user-a", "grins", "a.jpg")).toBe("user-a:grins:a.jpg");
  });

  it("keeps confirmed messages but excludes pending and expired copies", () => {
    const now = new Date("2026-11-17T09:00:00Z").getTime();
    const messages = [
      { client_id: "confirmed", body: "Bonjour", expires_at: null },
      { client_id: "pending", body: "Attente", status: "pending" as const, expires_at: null },
      { client_id: "expired", body: "Secret", expires_at: "2026-11-17T08:59:00Z" },
    ];
    expect(cacheableMessages(messages, now).map((m) => m.client_id)).toEqual(["confirmed"]);
  });

  it("queues only unfinished plain-text messages", () => {
    const messages = [
      { client_id: "text", status: "pending" as const, attachment_path: null },
      { client_id: "failed", status: "failed" as const, attachment_path: null },
      { client_id: "sent", attachment_path: null },
      { client_id: "photo", status: "pending" as const, attachment_path: "chat/photo.jpg" },
    ];
    expect(pendingTextMessages(messages).map((m) => m.client_id)).toEqual(["text", "failed"]);
  });

  it("merges a retried message only once by client_id", () => {
    const confirmed = [{ client_id: "same", body: "Serveur" }];
    const queued = [{ client_id: "same", body: "Local" }, { client_id: "next", body: "Suivant" }];
    expect(mergeQueuedMessages(confirmed, queued)).toEqual([confirmed[0], queued[1]]);
  });

  it("drops expired Grins and empty author groups", () => {
    const now = new Date("2026-11-17T09:00:00Z").getTime();
    const groups = [
      { author: "A", grins: [{ expires_at: "2026-11-17T09:01:00Z" }] },
      { author: "B", grins: [{ expires_at: "2026-11-17T08:59:00Z" }] },
    ];
    expect(activeGrinGroups(groups, now).map((g) => g.author)).toEqual(["A"]);
  });
});

describe("offline application shells", () => {
  it("allows only public client-rendered chat and Grin routes", () => {
    for (const path of ["/", "/chats", "/chat/abc-123", "/grins"]) expect(isOfflineAppPath(path)).toBe(true);
    for (const path of ["/settings", "/api/public/test", "/~oauth/callback", "/chat/abc/extra"]) expect(isOfflineAppPath(path)).toBe(false);
  });
});
