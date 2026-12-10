import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { supabase } from "@/integrations/supabase/client";
import { useSession } from "./auth";
import {
  clearDevicePush,
  messagingRegistration,
  refreshMessagingRegistration,
  sendBadgeWorkerMessage,
} from "./push-registration";
import { parseBadgeSnapshot, type BadgeSnapshot } from "./badge-snapshot";
import { syncOneSignalSession } from "./onesignal";

const READ_EVENT = "ogrin-notifications-read";
type Counts = Record<string, number>;
const NotificationContext = createContext<{ counts: Counts; total: number }>({
  counts: {},
  total: 0,
});

async function updateAppBadge(snapshot: BadgeSnapshot) {
  // The worker is the sole writer when installed: foreground and background share ordering.
  if ("serviceWorker" in navigator && (await messagingRegistration())?.active) {
    await sendBadgeWorkerMessage({ type: "BADGE_SNAPSHOT", snapshot });
    return;
  }
  if (snapshot.total > 0 && "setAppBadge" in navigator)
    await navigator.setAppBadge(snapshot.total).catch(() => {});
  if (snapshot.total === 0 && "clearAppBadge" in navigator)
    await navigator.clearAppBadge().catch(() => {});
}

export function NotificationsProvider({ children }: { children: ReactNode }) {
  const { session, loading } = useSession();
  const userId = session?.user.id ?? null;
  const previousUser = useRef<string | null>(null);
  const [state, setState] = useState<{ userId: string | null; counts: Counts }>({
    userId: null,
    counts: {},
  });
  const counts = state.userId === userId ? state.counts : {};
  const total = Object.values(counts).reduce((sum, count) => sum + count, 0);

  useEffect(() => {
    if (loading) return;
    void syncOneSignalSession(userId).catch(() => {
      console.error("OneSignal account synchronization failed");
    });
  }, [userId, loading]);

  useEffect(() => {
    if (loading) return;
    const changedAccount = !!previousUser.current && previousUser.current !== userId;
    previousUser.current = userId;
    if (!userId) {
      void clearDevicePush().catch(() => {});
      setState({ userId: null, counts: {} });
      return;
    }
    let alive = true;
    let pending = false;
    let again = false;
    let latestRevision = -1n;
    let debounce: ReturnType<typeof setTimeout> | undefined;
    const initialize = async () => {
      if (changedAccount) await clearDevicePush();
      await refreshMessagingRegistration().catch(() => {});
      if (alive) await sendBadgeWorkerMessage({ type: "BIND_BADGE", userId });
    };
    const initialized = initialize().catch(() => {});
    const refresh = async () => {
      if (!navigator.onLine) return;
      if (pending) {
        again = true;
        return;
      }
      pending = true;
      try {
        await initialized;
        if (!alive) return;
        const { data, error } = await supabase.rpc("notification_badge_snapshot");
        const snapshot = error ? null : parseBadgeSnapshot(data);
        if (alive && snapshot?.userId === userId && BigInt(snapshot.revision) >= latestRevision) {
          latestRevision = BigInt(snapshot.revision);
          setState({ userId, counts: snapshot.counts });
          await updateAppBadge(snapshot);
        }
      } catch {
        // Network/worker failures preserve the last confirmed count rather than inventing zero.
      } finally {
        pending = false;
        if (again && alive) {
          again = false;
          void refresh();
        }
      }
    };
    const schedule = () => {
      clearTimeout(debounce);
      debounce = setTimeout(() => void refresh(), 150);
    };
    void refresh();
    let subscribed = false;
    let lastRefresh = Date.now();
    const channel = supabase
      .channel(`unread:${userId}`, { config: { private: true } })
      .on("broadcast", { event: "changed" }, schedule)
      .subscribe((status) => {
        if (status !== "SUBSCRIBED") return;
        if (subscribed || Date.now() - lastRefresh > 10000) schedule();
        subscribed = true;
        lastRefresh = Date.now();
      });
    const visibleRefresh = () => {
      if (!document.hidden) void refresh();
    };
    window.addEventListener(READ_EVENT, visibleRefresh);
    window.addEventListener("online", visibleRefresh);
    window.addEventListener("focus", visibleRefresh);
    document.addEventListener("visibilitychange", visibleRefresh);
    // Expiring messages and other-tab reads must also clear badges.
    const timer = window.setInterval(visibleRefresh, 30000);
    return () => {
      alive = false;
      clearTimeout(debounce);
      clearInterval(timer);
      void supabase.removeChannel(channel);
      window.removeEventListener(READ_EVENT, visibleRefresh);
      window.removeEventListener("online", visibleRefresh);
      window.removeEventListener("focus", visibleRefresh);
      document.removeEventListener("visibilitychange", visibleRefresh);
    };
  }, [userId, loading]);
  return (
    <NotificationContext.Provider value={{ counts, total }}>
      {children}
    </NotificationContext.Provider>
  );
}

export const useUnreadNotifications = () => useContext(NotificationContext);

export async function markNotificationRead(conversationId: string) {
  if (document.hidden || !navigator.onLine) return;
  const { error } = await supabase.rpc("mark_notifications_read", {
    _conversation: conversationId,
  });
  if (!error) window.dispatchEvent(new Event(READ_EVENT));
}

export async function markNotificationUnread(conversationId: string) {
  const { error } = await supabase.rpc("mark_notifications_unread", {
    _conversation: conversationId,
  });
  if (error) throw new Error("Impossible de marquer cette discussion comme non lue");
  window.dispatchEvent(new Event(READ_EVENT));
}
