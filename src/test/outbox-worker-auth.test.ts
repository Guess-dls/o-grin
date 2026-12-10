import { describe, expect, it } from "vitest";
import {
  authenticateOutboxWorkerRequest,
  getOutboxWorkerFingerprint,
} from "@/lib/outbox-worker-auth.server";

describe("OneSignal worker authentication", () => {
  it("accepts the configured shared secret and never returns it", () => {
    process.env["OGRIN_OUTBOX_WORKER_SECRET"] = "worker-secret";
    const request = new Request("https://example.test/api/public/jobs/onesignal-push", {
      headers: { Authorization: "Bearer worker-secret" },
    });

    expect(authenticateOutboxWorkerRequest(request)).toBeNull();
    expect(getOutboxWorkerFingerprint("worker-secret")).toMatch(/^[0-9a-f]{64}$/);
    expect(getOutboxWorkerFingerprint("worker-secret")).not.toContain("worker-secret");
    delete process.env["OGRIN_OUTBOX_WORKER_SECRET"];
  });

  it("rejects a missing or incorrect bearer token", () => {
    process.env["OGRIN_OUTBOX_WORKER_SECRET"] = "worker-secret";

    expect(
      authenticateOutboxWorkerRequest(
        new Request("https://example.test/api/public/jobs/onesignal-push"),
      )?.status,
    ).toBe(401);
    expect(
      authenticateOutboxWorkerRequest(
        new Request("https://example.test/api/public/jobs/onesignal-push", {
          headers: { Authorization: "Bearer wrong-secret" },
        }),
      )?.status,
    ).toBe(401);
    delete process.env["OGRIN_OUTBOX_WORKER_SECRET"];
  });
});
