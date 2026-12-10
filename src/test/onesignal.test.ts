import { beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  isNativePlatform: vi.fn(),
  getPlatform: vi.fn(),
  initialize: vi.fn(async () => {}),
  login: vi.fn(async () => {}),
  updateUserJwt: vi.fn(async () => {}),
  addUserJwtInvalidatedListener: vi.fn(),
  invalidatedListener: undefined as
    | ((event: { externalId: string }) => void | Promise<void>)
    | undefined,
  currentUserId: "user-a",
  getIdentity: vi.fn(async () => ({ externalId: "user-a", jwt: "jwt-user-a" })),
  logout: vi.fn(async () => {}),
  clearAll: vi.fn(async () => {}),
  hasPermission: vi.fn(async () => false),
  requestPermission: vi.fn(async () => true),
  optIn: vi.fn(async () => {}),
  optOut: vi.fn(async () => {}),
  getOptedInAsync: vi.fn(async () => true),
  getIdAsync: vi.fn(async () => "11111111-2222-3333-4444-555555555555"),
  addEventListener: vi.fn(),
  registerSubscription: vi.fn(async () => ({ subscriptionId: "subscription" })),
  unregisterSubscription: vi.fn(async () => ({ removed: true })),
}));

vi.mock("@capacitor/core", () => ({
  Capacitor: {
    isNativePlatform: mocks.isNativePlatform,
    getPlatform: mocks.getPlatform,
  },
}));

vi.mock("@onesignal/capacitor-plugin", () => ({
  default: {
    initialize: mocks.initialize,
    login: mocks.login,
    updateUserJwt: mocks.updateUserJwt,
    addUserJwtInvalidatedListener: mocks.addUserJwtInvalidatedListener,
    logout: mocks.logout,
    Notifications: {
      addEventListener: mocks.addEventListener,
      clearAll: mocks.clearAll,
      hasPermission: mocks.hasPermission,
      requestPermission: mocks.requestPermission,
    },
    User: {
      pushSubscription: {
        getOptedInAsync: mocks.getOptedInAsync,
        getIdAsync: mocks.getIdAsync,
        optIn: mocks.optIn,
        optOut: mocks.optOut,
      },
    },
  },
}));

vi.mock("@/lib/onesignal-identity.functions", () => ({
  getOneSignalIdentity: mocks.getIdentity,
}));

vi.mock("@/lib/onesignal-subscription.functions", () => ({
  registerOneSignalSubscription: mocks.registerSubscription,
  unregisterOneSignalSubscription: mocks.unregisterSubscription,
}));

describe("native OneSignal integration", () => {
  beforeEach(() => {
    vi.resetModules();
    vi.clearAllMocks();
    mocks.isNativePlatform.mockReturnValue(true);
    mocks.getPlatform.mockReturnValue("android");
    mocks.currentUserId = "user-a";
    mocks.invalidatedListener = undefined;
    mocks.getIdentity.mockImplementation(async () => ({
      externalId: mocks.currentUserId,
      jwt: `jwt-${mocks.currentUserId}`,
    }));
    mocks.addUserJwtInvalidatedListener.mockImplementation(async (listener) => {
      mocks.invalidatedListener = listener;
      return { remove: async () => {} };
    });
    mocks.hasPermission.mockResolvedValue(false);
    mocks.requestPermission.mockResolvedValue(true);
    mocks.getOptedInAsync.mockResolvedValue(true);
    mocks.getIdAsync.mockResolvedValue("11111111-2222-3333-4444-555555555555");
  });

  it("initializes once, follows account switches, and clears old notifications", async () => {
    const { syncOneSignalSession } = await import("@/lib/onesignal");

    await syncOneSignalSession("user-a");
    mocks.currentUserId = "user-b";
    await syncOneSignalSession("user-b");
    await syncOneSignalSession(null);

    expect(mocks.initialize).toHaveBeenCalledTimes(1);
    expect(mocks.getIdentity).toHaveBeenNthCalledWith(1);
    expect(mocks.getIdentity).toHaveBeenNthCalledWith(2);
    expect(mocks.login).toHaveBeenNthCalledWith(1, "user-a", "jwt-user-a");
    expect(mocks.login).toHaveBeenNthCalledWith(2, "user-b", "jwt-user-b");
    expect(mocks.logout).toHaveBeenCalledTimes(1);
    expect(mocks.clearAll).toHaveBeenCalledTimes(2);
    expect(mocks.requestPermission).not.toHaveBeenCalled();
    expect(mocks.registerSubscription).toHaveBeenCalledTimes(2);
    expect(mocks.registerSubscription).toHaveBeenLastCalledWith({
      data: { onesignalId: "11111111-2222-3333-4444-555555555555" },
    });
    expect(mocks.unregisterSubscription).toHaveBeenCalledTimes(1);
  });

  it("retries subscription registration when an account switch fails", async () => {
    const { syncOneSignalSession } = await import("@/lib/onesignal");
    await syncOneSignalSession("user-a");
    mocks.currentUserId = "user-b";
    mocks.registerSubscription
      .mockRejectedValueOnce(new Error("registration unavailable"))
      .mockResolvedValueOnce({ subscriptionId: "subscription" });

    await expect(syncOneSignalSession("user-b")).rejects.toThrow(
      "registration unavailable",
    );
    await syncOneSignalSession("user-b");

    expect(mocks.login).toHaveBeenCalledTimes(3);
    expect(mocks.registerSubscription).toHaveBeenCalledTimes(3);
  });

  it("does not complete logout when the device association cannot be removed", async () => {
    const { syncOneSignalSession, disconnectOneSignal } = await import("@/lib/onesignal");
    await syncOneSignalSession("user-a");
    mocks.unregisterSubscription.mockRejectedValueOnce(
      new Error("cleanup unavailable"),
    );

    await expect(disconnectOneSignal()).rejects.toThrow("cleanup unavailable");
    expect(mocks.logout).not.toHaveBeenCalled();
  });

  it("refreshes only the authenticated user's invalidated identity token", async () => {
    const { syncOneSignalSession } = await import("@/lib/onesignal");
    await syncOneSignalSession("user-a");

    await mocks.invalidatedListener?.({ externalId: "other-user" });
    expect(mocks.getIdentity).toHaveBeenCalledTimes(1);
    expect(mocks.updateUserJwt).not.toHaveBeenCalled();

    await mocks.invalidatedListener?.({ externalId: "user-a" });
    expect(mocks.getIdentity).toHaveBeenCalledTimes(2);
    expect(mocks.updateUserJwt).toHaveBeenCalledWith("user-a", "jwt-user-a");
  });

  it("does not log in if the server-issued identity differs from the active Supabase user", async () => {
    mocks.getIdentity.mockResolvedValue({
      externalId: "different-user",
      jwt: "bound-to-different-user",
    });
    const { syncOneSignalSession } = await import("@/lib/onesignal");

    await expect(syncOneSignalSession("user-a")).rejects.toThrow(
      "Authenticated user changed during OneSignal synchronization",
    );
    expect(mocks.login).not.toHaveBeenCalled();
  });

  it("only requests permission after an explicit native opt-in", async () => {
    const { setNativePushEnabled } = await import("@/lib/onesignal");

    await setNativePushEnabled("user-a", true);

    expect(mocks.requestPermission).toHaveBeenCalledWith(false);
    expect(mocks.optIn).toHaveBeenCalledTimes(1);
    expect(mocks.optOut).not.toHaveBeenCalled();
    expect(mocks.registerSubscription).toHaveBeenCalledTimes(2);

    await setNativePushEnabled("user-a", false);

    expect(mocks.optOut).toHaveBeenCalledTimes(1);
    expect(mocks.clearAll).toHaveBeenCalledTimes(1);
    expect(mocks.unregisterSubscription).toHaveBeenCalledTimes(1);
  });

  it("does not register a subscription when the device is opted out", async () => {
    mocks.getOptedInAsync.mockResolvedValue(false);
    const { syncOneSignalSession } = await import("@/lib/onesignal");

    await syncOneSignalSession("user-a");

    expect(mocks.registerSubscription).not.toHaveBeenCalled();
    expect(mocks.getIdAsync).not.toHaveBeenCalled();
  });

  it("does not initialize OneSignal in a browser", async () => {
    mocks.isNativePlatform.mockReturnValue(false);
    const { syncOneSignalSession } = await import("@/lib/onesignal");

    await syncOneSignalSession("user-a");

    expect(mocks.initialize).not.toHaveBeenCalled();
  });
});
