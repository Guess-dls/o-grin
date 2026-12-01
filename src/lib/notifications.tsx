import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { supabase } from "@/integrations/supabase/client";
import { useSession } from "./auth";
import { clearDevicePush } from "./push-registration";

const READ_EVENT = "ogrin-notifications-read";
type Counts = Record<string, number>;
const NotificationContext = createContext<{ counts: Counts; total: number }>({ counts: {}, total: 0 });

async function updateAppBadge(total: number) {
  if (total > 0 && "setAppBadge" in navigator) await navigator.setAppBadge(total).catch(() => {});
  if (!total && "clearAppBadge" in navigator) await navigator.clearAppBadge().catch(() => {});
}

export function NotificationsProvider({ children }: { children: ReactNode }) {
  const { session, loading } = useSession();
  const userId = session?.user.id ?? null;
  const previousUser = useRef<string | null>(null);
  const [state, setState] = useState<{ userId: string | null; counts: Counts }>({ userId: null, counts: {} });
  const counts = state.userId === userId ? state.counts : {};
  const total = Object.values(counts).reduce((sum, count) => sum + count, 0);

  useEffect(() => {
    if (loading) return;
    if (!userId || (previousUser.current && previousUser.current !== userId)) void clearDevicePush().catch(() => {});
    previousUser.current = userId;
    if (!userId) { setState({ userId: null, counts: {} }); return; }
    let alive = true;
    let pending = false;
    let again = false;
    const refresh = async () => {
      if (!navigator.onLine) return;
      if (pending) { again = true; return; }
      pending = true;
      try {
        const { data, error } = await supabase.rpc("notification_unread_counts");
        if (alive && !error && data) {
          const next = Object.fromEntries(data.map((row) => [row.conversation_id, Number(row.unread_count)]));
          setState({ userId, counts: next });
        }
      } finally {
        pending = false;
        if (again && alive) { again = false; void refresh(); }
      }
    };
    void refresh();
    const channel = supabase.channel(`unread-${userId}-${Math.random().toString(36).slice(2)}`)
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "messages" }, () => void refresh())
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "messages" }, () => void refresh())
      .on("postgres_changes", { event: "*", schema: "public", table: "conversation_members", filter: `user_id=eq.${userId}` }, () => void refresh())
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "message_hidden", filter: `user_id=eq.${userId}` }, () => void refresh())
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "notification_reads", filter: `user_id=eq.${userId}` }, () => void refresh())
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "notification_reads", filter: `user_id=eq.${userId}` }, () => void refresh())
      .subscribe((status) => { if (status === "SUBSCRIBED") void refresh(); });
    const visibleRefresh = () => { if (!document.hidden) void refresh(); };
    window.addEventListener(READ_EVENT, visibleRefresh);
    window.addEventListener("online", visibleRefresh);
    window.addEventListener("focus", visibleRefresh);
    document.addEventListener("visibilitychange", visibleRefresh);
    // Expiring messages and other-tab reads must also clear badges.
    const timer = window.setInterval(visibleRefresh, 30000);
    return () => {
      alive = false;
      clearInterval(timer);
      void supabase.removeChannel(channel);
      window.removeEventListener(READ_EVENT, visibleRefresh);
      window.removeEventListener("online", visibleRefresh);
      window.removeEventListener("focus", visibleRefresh);
      document.removeEventListener("visibilitychange", visibleRefresh);
    };
  }, [userId, loading]);
  useEffect(() => { void updateAppBadge(total); }, [total]);
  return <NotificationContext.Provider value={{ counts, total }}>{children}</NotificationContext.Provider>;
}

export const useUnreadNotifications = () => useContext(NotificationContext);

export async function markNotificationRead(conversationId: string) {
  if (document.hidden || !navigator.onLine) return;
  const { error } = await supabase.rpc("mark_notifications_read", { _conversation: conversationId });
  if (!error) window.dispatchEvent(new Event(READ_EVENT));
}