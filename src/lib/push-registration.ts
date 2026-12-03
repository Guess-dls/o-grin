// Messaging worker has a distinct scope and never handles navigation or caches.
export async function sendBadgeWorkerMessage(message: unknown) {
  if (!("serviceWorker" in navigator)) return false;
  const registration = await messagingRegistration();
  const worker = registration?.active;
  if (!worker) return false;
  return new Promise<boolean>((resolve) => {
    const channel = new MessageChannel();
    const timer = setTimeout(() => { channel.port1.close(); resolve(false); }, 5000);
    channel.port1.onmessage = (event) => {
      clearTimeout(timer); channel.port1.close(); resolve(event.data?.ok === true);
    };
    worker.postMessage(message, [channel.port2]);
  });
}

export async function messagingRegistration() {
  return navigator.serviceWorker.getRegistration(new URL("/push/", location.origin).href);
}

// Existing subscribed devices must acquire the new messaging code after publication.
// Updating never creates an app-shell worker or a second push subscription.
export async function refreshMessagingRegistration() {
  if (!("serviceWorker" in navigator) || !navigator.onLine) return;
  const registration = await messagingRegistration();
  if (!registration) return;
  await registration.update();
  const worker = registration.installing ?? registration.waiting;
  if (!worker || worker.state === "activated") return;
  await new Promise<void>((resolve) => {
    const finish = () => { clearTimeout(timer); worker.removeEventListener("statechange", changed); resolve(); };
    const changed = () => { if (worker.state === "activated" || worker.state === "redundant") finish(); };
    const timer = setTimeout(finish, 10000);
    worker.addEventListener("statechange", changed);
    changed();
  });
}

export function pushAvailability() {
  if (!window.isSecureContext || !("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
    return "Sur iPhone, ajoutez O’Grin à l’écran d’accueil puis ouvrez-le depuis son icône. Sur les autres appareils, utilisez un navigateur compatible.";
  }
  if (window.self !== window.top) return "Ouvrez l’application dans un onglet séparé pour activer les notifications.";
  return null;
}

export async function subscribeToPush(publicKey: string) {
  const reason = pushAvailability();
  if (reason) throw new Error(reason);
  // This worker intentionally does not use the offline worker's preview guards.
  const registration = await navigator.serviceWorker.register("/push/worker.js", { scope: "/push/" });
  if (!registration.active) await new Promise<void>((resolve, reject) => {
    const worker = registration.installing ?? registration.waiting;
    if (!worker) { reject(new Error("Notifications indisponibles")); return; }
    const timer = window.setTimeout(() => reject(new Error("Activation des notifications trop longue")), 10000);
    worker.addEventListener("statechange", () => {
      if (worker.state === "activated") { clearTimeout(timer); resolve(); }
      if (worker.state === "redundant") { clearTimeout(timer); reject(new Error("Notifications indisponibles")); }
    });
  });
  const bytes = Uint8Array.from(atob(publicKey.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));
  const existing = await registration.pushManager.getSubscription();
  if (existing) return existing;
  let expired = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const pending = registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
  void pending.then((subscription) => { if (expired) void subscription.unsubscribe(); }).catch(() => {});
  try {
    return await Promise.race([
      pending,
      new Promise<PushSubscription>((_resolve, reject) => {
        timer = setTimeout(() => {
          expired = true;
          reject(new Error("Connexion aux notifications impossible. Réessayez depuis l’application publiée."));
        }, 15000);
      }),
    ]);
  } finally { if (timer) clearTimeout(timer); }
}

export async function clearDevicePush() {
  if (!("serviceWorker" in navigator)) return;
  const registration = await messagingRegistration();
  await sendBadgeWorkerMessage({ type: "CLEAR_NOTIFICATIONS" });
  const subscription = await registration?.pushManager.getSubscription();
  await subscription?.unsubscribe();
  if ("clearAppBadge" in navigator) await navigator.clearAppBadge().catch(() => {});
}