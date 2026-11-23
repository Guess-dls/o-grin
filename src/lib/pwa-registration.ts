import { refuseServiceWorker } from "./pwa-policy";

// The only app-shell registrar. Preview and development must never retain an app worker.
export async function registerAppWorker() {
  if (!("serviceWorker" in navigator)) return;
  const refused = refuseServiceWorker({
    production: import.meta.env.PROD,
    framed: window.self !== window.top,
    hostname: window.location.hostname.toLowerCase(),
    disabled: new URLSearchParams(window.location.search).get("sw") === "off",
    secure: window.location.protocol === "https:",
  });
  if (refused) {
    const registrations = await navigator.serviceWorker.getRegistrations();
    await Promise.all(registrations.filter((r) => {
      const worker = r.active ?? r.waiting ?? r.installing;
      return worker && new URL(worker.scriptURL).origin === window.location.origin
        && new URL(worker.scriptURL).pathname === "/sw.js";
    }).map((r) => r.unregister()));
    return;
  }
  const registration = await navigator.serviceWorker.register("/sw.js", { scope: "/", updateViaCache: "none" });
  // Generated worker uses skipWaiting + clientsClaim; no disruptive forced reload.
  await registration.update();
}