export const INSTALL_DELAY_MS = 8000;
export const INSTALL_SNOOZE_MS = 7 * 24 * 60 * 60 * 1000;
export const INSTALL_SNOOZE_KEY = "ogrin-install-later-until";

export function isIOS(userAgent: string, platform: string, touchPoints: number) {
  return /iPad|iPhone|iPod/i.test(userAgent) || (platform === "MacIntel" && touchPoints > 1);
}

export function shouldOfferInstall(installed: boolean, until: number, now: number) {
  return !installed && (!Number.isFinite(until) || until <= now);
}

export function isPreviewHostname(host: string) {
  const hostname = host.toLowerCase();
  const lovableDomain = /\.(lovable\.app|gpt-eng\.com|gptengineer\.run)$/.test(hostname);
  const label = hostname.split(".")[0] ?? "";
  return (lovableDomain && (/^(?:id-preview|preview)(?:-[a-z0-9]+)?--.+$/.test(label) || /^project--.+-dev$/.test(label)))
    || /(^|\.)(lovableproject\.com|lovableproject-dev\.com|beta\.lovable\.dev)$/.test(hostname);
}

export function refuseServiceWorker({ production, framed, hostname, disabled, secure }: {
  production: boolean; framed: boolean; hostname: string; disabled: boolean; secure: boolean;
}) {
  return !production || framed || isPreviewHostname(hostname) || disabled || !secure;
}

/** Only client-rendered, non-personalized shells may be reused for offline navigation. */
export function isOfflineAppPath(pathname: string) {
  return /^(?:\/|\/chats\/?|\/chat\/[^/]+\/?|\/grins\/?)$/.test(pathname);
}
