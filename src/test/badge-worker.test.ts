// @vitest-environment node
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import { IDBFactory } from "fake-indexeddb";
import { beforeEach, describe, expect, it, vi } from "vitest";

type Handler = (event: Record<string, unknown>) => void;
const user = "11111111-1111-4111-8111-111111111111";
const other = "22222222-2222-4222-8222-222222222222";
const source = { url: "https://app.example/chats" };
let handlers: Record<string, Handler>;
let setBadge: ReturnType<typeof vi.fn>;
let clearBadge: ReturnType<typeof vi.fn>;
let showNotification: ReturnType<typeof vi.fn>;
let closeAlert: ReturnType<typeof vi.fn>;
let windows: { visibilityState: string; url: string }[];

async function dispatch(type: string, data: unknown) {
  const handler = handlers[type];
  if (!handler) throw new Error(`Missing ${type} handler`);
  let work: Promise<unknown> | undefined;
  handler({ data: type === "push" ? { json: () => data } : data, source, ports: [], waitUntil: (promise: Promise<unknown>) => { work = promise; } });
  await work;
}
const snapshot = (total: number, revision: string, userId = user) => ({ userId, revision, total });
beforeEach(() => {
  handlers = {}; windows = [];
  setBadge = vi.fn().mockResolvedValue(undefined);
  clearBadge = vi.fn().mockResolvedValue(undefined);
  closeAlert = vi.fn();
  showNotification = vi.fn().mockResolvedValue(undefined);
  const self = {
    location: { origin: "https://app.example" }, navigator: { setAppBadge: setBadge, clearAppBadge: clearBadge },
    registration: { pushManager: { getSubscription: async () => ({}) }, getNotifications: async () => [{ close: closeAlert }], showNotification },
    clients: { matchAll: async () => windows },
    addEventListener: (name: string, handler: Handler) => { handlers[name] = handler; },
  };
  runInNewContext(readFileSync("public/push/worker.js", "utf8"), { self, indexedDB: new IDBFactory(), URL, BigInt, Number, Promise });
});

describe("real messaging worker badge handling", () => {
  it("applies the exact server total while the app is closed", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("push", snapshot(125, "2"));
    expect(setBadge).toHaveBeenLastCalledWith(125);
    expect(showNotification).toHaveBeenCalledTimes(1);
  });
  it("coalesces multiple messages without incrementing an invented local total", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("push", snapshot(1, "2"));
    await dispatch("push", snapshot(7, "3"));
    expect(setBadge).toHaveBeenLastCalledWith(7);
    expect(showNotification.mock.calls.map((call) => (call[1] as { tag: string }).tag)).toEqual(["ogrin-unread", "ogrin-unread"]);
  });
  it("updates in background and does not duplicate visible-app alerts", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    windows = [{ visibilityState: "hidden", url: source.url }];
    await dispatch("push", snapshot(3, "2"));
    expect(showNotification).toHaveBeenCalledTimes(1);
    windows = [{ visibilityState: "visible", url: source.url }];
    await dispatch("push", snapshot(4, "3"));
    expect(setBadge).toHaveBeenLastCalledWith(4);
    expect(showNotification).toHaveBeenCalledTimes(1);
  });
  it("reads one message then clears only on a confirmed zero", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("push", snapshot(3, "2"));
    clearBadge.mockClear();
    await dispatch("push", snapshot(2, "3"));
    expect(setBadge).toHaveBeenLastCalledWith(2);
    expect(clearBadge).not.toHaveBeenCalled();
    await dispatch("push", snapshot(0, "4"));
    expect(clearBadge).toHaveBeenCalledOnce();
    expect(closeAlert).toHaveBeenCalled();
  });
  it("ignores duplicated, outdated and malformed deliveries", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("push", snapshot(4, "8"));
    clearBadge.mockClear();
    await dispatch("push", snapshot(0, "7"));
    await dispatch("push", snapshot(4, "8"));
    await dispatch("push", { ...snapshot(0, "9"), total: "0" });
    expect(clearBadge).not.toHaveBeenCalled();
    expect(setBadge).toHaveBeenCalledTimes(1);
    expect(showNotification).toHaveBeenCalledTimes(1);
  });
  it("clears on logout and rejects pushes belonging to the previous account", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("push", snapshot(5, "5"));
    await dispatch("message", { type: "CLEAR_NOTIFICATIONS" });
    await dispatch("push", snapshot(6, "6"));
    await dispatch("message", { type: "BIND_BADGE", userId: other });
    await dispatch("push", snapshot(7, "7"));
    await dispatch("push", snapshot(2, "2", other));
    expect(setBadge.mock.calls.map((call) => call[0])).toEqual([5, 2]);
    expect(clearBadge).toHaveBeenCalled();
  });
  it("synchronizes marking unread after a read without resurrecting delayed older pushes", async () => {
    await dispatch("message", { type: "BIND_BADGE", userId: user });
    await dispatch("message", { type: "BADGE_SNAPSHOT", snapshot: snapshot(0, "10") });
    await dispatch("push", snapshot(1, "11"));
    await dispatch("push", snapshot(0, "10"));
    expect(setBadge).toHaveBeenLastCalledWith(1);
  });
});