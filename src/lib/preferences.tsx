import { useCallback, useEffect, useState } from "react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { defaultPreferences, preferencesSchema, type Preferences } from "./settings-schema";
import { messagingRegistration } from "./push-registration";
import { isAndroidNativePush } from "./onesignal";

const CACHE = "ogrin-preferences";
const EVT = "ogrin-preferences-change";

export function parsePreferences(raw: unknown): Preferences {
  const obj = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const out: Record<string, unknown> = { ...defaultPreferences };
  for (const [k, v] of Object.entries(obj)) {
    const field = preferencesSchema.shape[k as keyof Preferences];
    if (field?.safeParse(v).success) out[k] = v;
  }
  return out as Preferences;
}

export function applyPreferences(p: Preferences) {
  const root = document.documentElement;
  const dark =
    p.theme === "dark" ||
    (p.theme === "system" && matchMedia("(prefers-color-scheme: dark)").matches);
  root.classList.toggle("dark", dark);
  root.classList.toggle("light", !dark);
  root.classList.remove("accent-rose", "accent-green");
  if (p.accent !== "orange") root.classList.add(`accent-${p.accent}`);
  root.classList.toggle("contrast-high", p.highContrast);
  root.classList.toggle("motion-reduce", p.reducedMotion);
  root.style.fontSize = `${p.textSize === "small" ? p.fontSize - 2 : p.textSize === "large" ? p.fontSize + 2 : p.fontSize}px`;
}

/** Account-synced preferences: cached locally for instant paint, persisted per user, live-updated across devices. */
export function usePreferences(userId: string | null) {
  const [prefs, setPrefs] = useState<Preferences>(defaultPreferences);
  const [loading, setLoading] = useState(true);
  useEffect(() => {
    try {
      setPrefs(
        parsePreferences(JSON.parse(localStorage.getItem(`${CACHE}-${userId ?? "guest"}`) ?? "{}")),
      );
    } catch {
      /* ignore */
    }
    const f = (e: Event) => setPrefs((e as CustomEvent<Preferences>).detail);
    window.addEventListener(EVT, f);
    return () => window.removeEventListener(EVT, f);
  }, [userId]);
  useEffect(() => {
    if (!userId) {
      setPrefs(defaultPreferences);
      setLoading(false);
      return;
    }
    setLoading(true);
    const publish = (raw: unknown) => {
      const p = parsePreferences(raw);
      localStorage.setItem(`${CACHE}-${userId}`, JSON.stringify(p));
      window.dispatchEvent(new CustomEvent(EVT, { detail: p }));
    };
    supabase
      .from("user_preferences")
      .select("preferences")
      .eq("user_id", userId)
      .maybeSingle()
      .then(({ data, error }) => {
        if (error) toast.error("Préférences indisponibles");
        else publish(data?.preferences ?? {});
        setLoading(false);
      });
    const ch = supabase
      .channel(`prefs-${Math.random().toString(36).slice(2)}`)
      .on(
        "postgres_changes",
        { event: "*", schema: "public", table: "user_preferences", filter: `user_id=eq.${userId}` },
        (p) => publish((p.new as { preferences?: unknown }).preferences),
      )
      .subscribe();
    return () => {
      supabase.removeChannel(ch);
    };
  }, [userId]);
  const update = useCallback(
    async (patch: Partial<Preferences>) => {
      if (!userId) return false;
      const prev = prefs;
      const next = parsePreferences({ ...prefs, ...patch });
      window.dispatchEvent(new CustomEvent(EVT, { detail: next }));
      const validated = preferencesSchema.partial().safeParse(patch);
      if (!validated.success) {
        toast.error("Réglage invalide");
        return false;
      }
      const { data, error } = await supabase.rpc("save_preferences", { _patch: validated.data });
      if (error) {
        window.dispatchEvent(new CustomEvent(EVT, { detail: prev }));
        toast.error("Réglage non enregistré");
        return false;
      }
      const saved = parsePreferences(data);
      localStorage.setItem(`${CACHE}-${userId}`, JSON.stringify(saved));
      window.dispatchEvent(new CustomEvent(EVT, { detail: saved }));
      return true;
    },
    [prefs, userId],
  );
  useEffect(() => {
    applyPreferences(prefs);
  }, [prefs]);
  return { prefs, update, loading };
}

import { createContext, useContext, useRef, type ReactNode } from "react";
import { useSession } from "./auth";

type Ctx = ReturnType<typeof usePreferences> & { userId: string | null };
const PrefsContext = createContext<Ctx | null>(null);

export function PreferencesProvider({ children }: { children: ReactNode }) {
  const { session } = useSession();
  const userId = session?.user.id ?? null;
  const value = usePreferences(userId);
  useEffect(() => {
    const m = matchMedia("(prefers-color-scheme: dark)");
    const sync = () => applyPreferences(value.prefs);
    m.addEventListener("change", sync);
    return () => m.removeEventListener("change", sync);
  }, [value.prefs]);
  useMessageNotifications(userId, value.prefs);
  return <PrefsContext.Provider value={{ ...value, userId }}>{children}</PrefsContext.Provider>;
}

export function useSettings() {
  const v = useContext(PrefsContext);
  if (!v) throw new Error("PreferencesProvider missing");
  return v;
}

export function shouldNotify(p: Preferences, muted: boolean, hidden: boolean) {
  return p.notifications && !p.dnd && !muted && hidden;
}

const TONES = { soft: 520, bright: 880, bell: 660 } as const;
export function playTone(kind: Preferences["ringtone"]) {
  const ctx = new AudioContext();
  const o = ctx.createOscillator();
  const g = ctx.createGain();
  o.frequency.value = TONES[kind];
  g.gain.setValueAtTime(0.15, ctx.currentTime);
  g.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.5);
  o.connect(g);
  g.connect(ctx.destination);
  o.start();
  o.stop(ctx.currentTime + 0.5);
  o.onended = () => {
    void ctx.close();
  };
}

/** Alerts while the app is open in a background tab. Closed-app push requires an external push service. */
function useMessageNotifications(userId: string | null, prefs: Preferences) {
  const ref = useRef(prefs);
  ref.current = prefs;
  useEffect(() => {
    if (!userId) return;
    const ch = supabase
      .channel(`notify-${Math.random().toString(36).slice(2)}`)
      .on(
        "postgres_changes",
        { event: "INSERT", schema: "public", table: "messages" },
        async (e) => {
          const m = e.new as {
            sender_id: string;
            conversation_id: string;
            body: string;
            kind: string;
          };
          if (m.sender_id === userId || m.kind === "system") return;
          const { data } = await supabase
            .from("conversation_preferences")
            .select("muted")
            .eq("user_id", userId)
            .eq("conversation_id", m.conversation_id)
            .maybeSingle();
          const p = ref.current;
          if (!shouldNotify(p, !!data?.muted, document.hidden)) return;
          if (isAndroidNativePush()) return;
          // Registered devices receive the server push instead of a duplicate local alert.
          if ("serviceWorker" in navigator) {
            const registration = await messagingRegistration().catch(() => undefined);
            if (await registration?.pushManager.getSubscription()) return;
          }
          if (typeof Notification !== "undefined" && Notification.permission === "granted")
            new Notification("O'Grin", {
              body: p.previews && m.body ? m.body.slice(0, 120) : "Nouveau message",
              icon: "/favicon.png",
            });
          if (p.sound) playTone(p.ringtone);
          if (p.vibration) navigator.vibrate?.(180);
        },
      )
      .subscribe();
    return () => {
      supabase.removeChannel(ch);
    };
  }, [userId]);
}
