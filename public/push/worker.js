/* Cache-free messaging worker. IndexedDB holds ONLY account binding and badge revision,
   never tokens, messages, media or HTML. All writes are serialized to reject stale pushes. */
let badgeWork = Promise.resolve();
function serial(task) {
  const work = badgeWork.then(task);
  badgeWork = work.catch(() => {});
  return work;
}
function badgeState(write) {
  return new Promise((resolve, reject) => {
    const opening = indexedDB.open("ogrin-device-badge", 1);
    opening.onupgradeneeded = () => opening.result.createObjectStore("binding");
    opening.onerror = () => reject(opening.error);
    opening.onsuccess = () => {
      const db = opening.result;
      const tx = db.transaction("binding", write ? "readwrite" : "readonly");
      const store = tx.objectStore("binding");
      const read = store.get("current");
      let result;
      read.onsuccess = () => {
        result = read.result ?? { userId: null, revision: "-1", total: null };
        if (write) { result = write(result); store.put(result, "current"); }
      };
      tx.oncomplete = () => { db.close(); resolve(result); };
      tx.onerror = () => { db.close(); reject(tx.error); };
    };
  });
}
async function clearAlerts() {
  const items = await self.registration.getNotifications();
  items.forEach((item) => item.close());
}
async function nativeBadge(total) {
  if (total === 0 && self.navigator.clearAppBadge) await self.navigator.clearAppBadge().catch(() => {});
  if (total > 0 && self.navigator.setAppBadge) await self.navigator.setAppBadge(total).catch(() => {});
}
async function applySnapshot(data) {
  if (!data || typeof data.userId !== "string" || typeof data.revision !== "string"
    || !/^\d{1,19}$/.test(data.revision) || !Number.isSafeInteger(data.total) || data.total < 0) return false;
  const state = await badgeState();
  if (state.userId !== data.userId || BigInt(data.revision) <= BigInt(state.revision)) return false;
  // Persist before displaying: a retried/out-of-order push cannot resurrect an old badge.
  await badgeState(() => ({ userId: data.userId, revision: data.revision, total: data.total }));
  await nativeBadge(data.total);
  if (data.total === 0) await clearAlerts();
  return true;
}
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));
self.addEventListener("message", (event) => {
  // Only same-origin windows can bind the device; push payloads cannot change accounts.
  if (!event.source?.url || new URL(event.source.url).origin !== self.location.origin) return;
  const work = serial(async () => {
    const data = event.data;
    if (data?.type === "CLEAR_NOTIFICATIONS") {
      await badgeState(() => ({ userId: null, revision: "-1", total: null }));
      await nativeBadge(0);
      await clearAlerts();
    } else if (data?.type === "BIND_BADGE" && typeof data.userId === "string") {
      const state = await badgeState();
      if (state.userId !== data.userId) {
        await badgeState(() => ({ userId: data.userId, revision: "-1", total: null }));
        await nativeBadge(0);
        await clearAlerts();
      }
    } else if (data?.type === "BADGE_SNAPSHOT") await applySnapshot(data.snapshot);
    event.ports?.[0]?.postMessage({ ok: true });
  });
  event.waitUntil(work.catch(() => event.ports?.[0]?.postMessage({ ok: false })));
});
self.addEventListener("push", (event) => {
  event.waitUntil(serial(async () => {
    const subscription = await self.registration.pushManager.getSubscription();
    if (!subscription) return;
    let data;
    try { data = event.data?.json(); } catch { data = {}; }
    const previous = await badgeState();
    if (!await applySnapshot(data)) return;
    const increased = previous.total !== null && data.total > previous.total;
    const id = typeof data?.conversationId === "string" && /^[0-9a-f-]{36}$/i.test(data.conversationId) ? data.conversationId : null;
    const path = id ? `/chat/${id}` : "/chats";
    const clients = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    // Web Push is user-visible-only (not silent background execution on iOS).
    // Closed apps get a single replacing summary, including read/sync updates.
    if (clients.some((client) => client.visibilityState === "visible" && new URL(client.url).origin === self.location.origin)) return;
    await self.registration.showNotification("O'Grin", {
      body: data.total === 0 ? "Tous vos messages ont été lus" : `${data.total > 99 ? "99+" : data.total} message${data.total > 1 ? "s" : ""} non lu${data.total > 1 ? "s" : ""}`,
      icon: "/icons/icon-192.png",
      badge: "/icons/icon-192.png",
      tag: "ogrin-unread",
      data: { path },
      silent: !increased || data?.sound !== true,
      // NotificationOptions forbids vibrate together with silent: true.
      ...(increased && data?.sound === true && data?.vibration ? { vibrate: [180] } : {}),
    });
    // On Android the launcher badges notifications, not the native API. Do not leave
    // an unread notification behind after a confirmed zero.
    if (data.total === 0 && !self.navigator.setAppBadge) await clearAlerts();
  }));
});
self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  event.waitUntil((async () => {
    const path = event.notification.data?.path;
    const target = new URL(typeof path === "string" && /^\/chat\/[0-9a-f-]{36}$/i.test(path) ? path : "/chats", self.location.origin).href;
    const clients = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    const existing = clients.find((client) => new URL(client.url).origin === self.location.origin);
    if (existing) { await existing.navigate(target); await existing.focus(); }
    else await self.clients.openWindow(target);
  })());
});