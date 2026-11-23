import { describe, expect, it } from "vitest";
import { INSTALL_DELAY_MS, INSTALL_SNOOZE_MS, isIOS, refuseServiceWorker, shouldOfferInstall } from "@/lib/pwa-policy";

describe("installation rules", () => {
  it("waits eight seconds before offering installation", () => expect(INSTALL_DELAY_MS).toBe(8000));
  it("snoozes for seven days after dismissal", () => {
    expect(INSTALL_SNOOZE_MS).toBe(604800000);
    expect(shouldOfferInstall(false, 1000 + INSTALL_SNOOZE_MS, 1001)).toBe(false);
    expect(shouldOfferInstall(false, 1000 + INSTALL_SNOOZE_MS, 1000 + INSTALL_SNOOZE_MS)).toBe(true);
  });
  it("never offers installation to standalone users", () => expect(shouldOfferInstall(true, 0, 1000)).toBe(false));
  it("detects iPhone and desktop-mode iPad without treating Android as iOS", () => {
    expect(isIOS("iPhone", "iPhone", 1)).toBe(true);
    expect(isIOS("Safari", "MacIntel", 5)).toBe(true);
    expect(isIOS("Android", "Linux", 5)).toBe(false);
  });
});

describe("service worker safety", () => {
  const base = { production: true, framed: false, hostname: "ogrin.example", disabled: false, secure: true };
  it("allows the HTTPS published app", () => expect(refuseServiceWorker(base)).toBe(false));
  it("refuses every preview family but allows custom domains", () => {
    for (const hostname of ["id-preview--abc.lovable.app", "preview-2--abc.gpt-eng.com", "project--abc-dev.lovable.app", "abc.lovableproject.com", "beta.lovable.dev"]) {
      expect(refuseServiceWorker({ ...base, hostname })).toBe(true);
    }
    expect(refuseServiceWorker({ ...base, hostname: "preview-v2--shop.example.com" })).toBe(false);
  });
  it("refuses development, iframe, insecure origins and the kill switch", () => {
    for (const override of [{ production: false }, { framed: true }, { secure: false }, { disabled: true }]) {
      expect(refuseServiceWorker({ ...base, ...override })).toBe(true);
    }
  });
});