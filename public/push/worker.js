/* Dedicated messaging worker: no fetch handler, offline cache or personalized storage. */
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));
self.addEventListener("message", (event) => {
  if (event.data?.type !== "CLEAR_NOTIFICATIONS") return;
  event.waitUntil(self.registration.getNotifications().then((items) => items.forEach((item) => item.close())));
});
self.addEventListener("push", (event) => {
  event.waitUntil((async () => {
    const subscription = await self.registration.pushManager.getSubscription();
    if (!subscription) return;
    let data;
    try { data = event.data?.json(); } catch { data = {}; }
    const id = typeof data?.conversationId === "string" && /^[0-9a-f-]{36}$/i.test(data.conversationId) ? data.conversationId : null;
    const path = id ? `/chat/${id}` : "/chats";
    const clients = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    if (clients.some((client) => client.visibilityState === "visible" && new URL(client.url).pathname === path)) return;
    if (self.navigator.setAppBadge) await self.navigator.setAppBadge().catch(() => {});
    await self.registration.showNotification("O'Grin", {
      body: typeof data?.body === "string" ? data.body.slice(0, 120) : "Nouveau message",
      icon: "/icons/icon-192.png",
      badge: "/icons/icon-192.png",
      tag: id ? `chat-${id}` : "new-message",
      data: { path },
      silent: data?.sound !== true,
      ...(data?.vibration ? { vibrate: [180] } : {}),
    });
  })());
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