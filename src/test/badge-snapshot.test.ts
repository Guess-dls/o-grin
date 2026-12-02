import { describe, expect, it } from "vitest";
import { parseBadgeSnapshot } from "@/lib/badge-snapshot";
import { badgeLabel } from "@/lib/notification-policy";

describe("authoritative badge snapshots", () => {
  const base = { userId: "owner", revision: "7", total: 3, counts: { first: 1, second: 2 } };
  it("counts all unread messages across conversations", () => expect(parseBadgeSnapshot(base)?.total).toBe(3));
  it("does not turn failed or inconsistent reads into a zero badge", () => {
    expect(parseBadgeSnapshot(null)).toBeNull();
    expect(parseBadgeSnapshot({ ...base, total: 0 })).toBeNull();
    expect(parseBadgeSnapshot({ ...base, total: -1 })).toBeNull();
  });
  it("keeps the native count exact above 99, while fallback uses 99+", () => {
    expect(parseBadgeSnapshot({ ...base, total: 125, counts: { first: 125 } })?.total).toBe(125);
    expect(badgeLabel(99)).toBe("99");
    expect(badgeLabel(100)).toBe("99+");
  });
  it("accepts a confirmed zero only after all conversations are read", () => {
    expect(parseBadgeSnapshot({ ...base, total: 0, counts: { first: 0, second: 0 } })?.total).toBe(0);
  });
});