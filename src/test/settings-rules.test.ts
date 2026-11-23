import { describe, expect, it } from "vitest";
import { shouldNotify } from "@/lib/preferences";
import {
  preferencesSchema,
  deletionSchema,
  accountDetailsSchema,
  archiveSchema,
} from "@/lib/settings-schema";
describe("Settings rules", () => {
  it("does not notify when do not disturb is enabled", () =>
    expect(
      shouldNotify(preferencesSchema.parse({ notifications: true, dnd: true }), false, true),
    ).toBe(false));
  it("does not notify for muted conversations", () =>
    expect(shouldNotify(preferencesSchema.parse({ notifications: true }), true, true)).toBe(false));
  it("notifies only when enabled and app is in background", () => {
    const p = preferencesSchema.parse({ notifications: true });
    expect(shouldNotify(p, false, true)).toBe(true);
    expect(shouldNotify(p, false, false)).toBe(false);
  });
  it("accepts 24-hour disappearing messages", () =>
    expect(preferencesSchema.parse({ disappear: 86400 }).disappear).toBe(86400));
  it("accepts 7-day disappearing messages", () =>
    expect(preferencesSchema.parse({ disappear: 604800 }).disappear).toBe(604800));
  it("accepts 90-day disappearing messages", () =>
    expect(preferencesSchema.parse({ disappear: 7776000 }).disappear).toBe(7776000));
  it("rejects unsupported default duration", () =>
    expect(preferencesSchema.safeParse({ disappear: 3600 }).success).toBe(false));
  it("requires deletion confirmation and acknowledgement", () => {
    expect(
      deletionSchema.safeParse({ confirmation: "SUPPRIMER", acknowledged: true }).success,
    ).toBe(true);
    expect(
      deletionSchema.safeParse({ confirmation: "SUPPRIMER", acknowledged: false }).success,
    ).toBe(false);
    expect(deletionSchema.safeParse({ confirmation: "", acknowledged: true }).success).toBe(false);
  });
  it("validates telephone before saving", () => {
    expect(
      accountDetailsSchema.safeParse({
        first_name: "A",
        last_name: "B",
        bio: "",
        phone: "not a number",
      }).success,
    ).toBe(false);
  });
  it("rejects foreign archive formats", () =>
    expect(archiveSchema.safeParse({ format: "other", version: 1, messages: [] }).success).toBe(
      false,
    ));
});
