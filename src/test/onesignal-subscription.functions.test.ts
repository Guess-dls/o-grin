import { afterEach, describe, expect, it, vi } from "vitest";

const serverFnHarness = vi.hoisted(() => ({
  handlers: [] as Array<(...args: never[]) => unknown>,
}));

vi.mock("@tanstack/react-start", () => ({
  createServerFn: () => ({
    middleware: () => ({
      inputValidator: () => ({
        handler: (handler: (...args: never[]) => unknown) => {
          serverFnHarness.handlers.push(handler);
          return handler;
        },
      }),
    }),
  }),
}));

vi.mock("@/integrations/supabase/auth-middleware", () => ({
  requireSupabaseAuth: {},
}));

const subscriptionFunctions = await import("@/lib/onesignal-subscription.functions");

afterEach(() => {
  vi.restoreAllMocks();
});

describe("OneSignal subscription server functions", () => {
  it("registers the device ID with the authenticated Supabase context", async () => {
    const rpc = vi.fn(async () => ({
      data: "subscription-row",
      error: null,
    }));
    const { registerOneSignalSubscription } = subscriptionFunctions;
    const handler = serverFnHarness.handlers[0];

    expect(registerOneSignalSubscription).toBe(handler);
    const result = await handler?.({
      context: { userId: "authenticated-user", supabase: { rpc } },
      data: { onesignalId: "11111111-2222-3333-4444-555555555555" },
    } as never);

    expect(rpc).toHaveBeenCalledWith("register_onesignal_subscription", {
      _onesignal_id: "11111111-2222-3333-4444-555555555555",
    });
    expect(result).toEqual({ subscriptionId: "subscription-row" });
  });

  it("removes only the supplied device association", async () => {
    const rpc = vi.fn(async () => ({ data: true, error: null }));
    const { unregisterOneSignalSubscription } = subscriptionFunctions;
    const handler = serverFnHarness.handlers[1];

    expect(unregisterOneSignalSubscription).toBe(handler);
    const result = await handler?.({
      context: { userId: "authenticated-user", supabase: { rpc } },
      data: { onesignalId: "11111111-2222-3333-4444-555555555555" },
    } as never);

    expect(rpc).toHaveBeenCalledWith("unregister_onesignal_subscription", {
      _onesignal_id: "11111111-2222-3333-4444-555555555555",
    });
    expect(result).toEqual({ removed: true });
  });

  it("rejects malformed OneSignal subscription IDs", async () => {
    const { registerOneSignalSubscription } = subscriptionFunctions;
    const handler = serverFnHarness.handlers[0];

    expect(registerOneSignalSubscription).toBe(handler);
    await expect(
      handler?.({
        context: { userId: "authenticated-user", supabase: { rpc: vi.fn() } },
        data: { onesignalId: "not-a-device-id" },
      } as never),
    ).rejects.toThrow();
  });
});
