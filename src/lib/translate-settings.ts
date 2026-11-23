import { useEffect, useState } from "react";
import { useSettings } from "./preferences";

export const LANGUAGES = [
  { code: "fr", label: "Français", name: "French" },
  { code: "en", label: "English", name: "English" },
  { code: "es", label: "Español", name: "Spanish" },
  { code: "pt", label: "Português", name: "Portuguese" },
  { code: "de", label: "Deutsch", name: "German" },
  { code: "it", label: "Italiano", name: "Italian" },
  { code: "ar", label: "العربية", name: "Arabic" },
  { code: "zh", label: "中文", name: "Chinese" },
  { code: "ru", label: "Русский", name: "Russian" },
  { code: "tr", label: "Türkçe", name: "Turkish" },
  { code: "sw", label: "Kiswahili", name: "Swahili" },
];

export type TranslateSettings = { on: boolean; lang: string; out: string };
const KEY = "privy-translate";
const EVT = "privy-translate-change";
const DEF: TranslateSettings = { on: false, lang: "fr", out: "en" };
const ok = (c: unknown) => LANGUAGES.some((l) => l.code === c);

function read(): TranslateSettings {
  try {
    const v = JSON.parse(localStorage.getItem(KEY) ?? "null");
    if (v && typeof v.on === "boolean" && ok(v.lang))
      return { on: v.on, lang: v.lang, out: ok(v.out) ? v.out : DEF.out };
  } catch {
    /* ignore */
  }
  return DEF;
}

export const langName = (code: string) => LANGUAGES.find((l) => l.code === code)?.name ?? "French";
export const langLabel = (code: string) => LANGUAGES.find((l) => l.code === code)?.label ?? code;

export function useTranslateSettings() {
  const { prefs, update } = useSettings();
  const settings: TranslateSettings = {
    on: prefs.translation,
    lang: prefs.language,
    out: prefs.outgoingLanguage,
  };
  const set = (p: Partial<TranslateSettings>) => {
    void update({
      ...(p.on !== undefined ? { translation: p.on } : {}),
      ...(p.lang && ok(p.lang) ? { language: p.lang as typeof prefs.language } : {}),
      ...(p.out && ok(p.out) ? { outgoingLanguage: p.out as typeof prefs.outgoingLanguage } : {}),
    });
  };
  return [settings, set] as const;
}

/** Per-conversation override of the exchange languages; falls back to the global settings. */
export function useChatTranslate(convId: string) {
  const [global] = useTranslateSettings();
  const { userId } = useSettings();
  const key = `${KEY}-${userId}-conv-${convId}`;
  const [own, setOwn] = useState<TranslateSettings | null>(null);
  useEffect(() => {
    const f = () => {
      try {
        const v = JSON.parse(localStorage.getItem(key) ?? "null");
        setOwn(v && ok(v.lang) && ok(v.out) ? v : null);
      } catch {
        setOwn(null);
      }
    };
    f();
    window.addEventListener(EVT, f);
    return () => window.removeEventListener(EVT, f);
  }, [key]);
  const effective = own ?? global;
  const update = (p: Partial<TranslateSettings>) => {
    localStorage.setItem(key, JSON.stringify({ ...effective, ...p }));
    window.dispatchEvent(new Event(EVT));
  };
  const reset = () => {
    localStorage.removeItem(key);
    window.dispatchEvent(new Event(EVT));
  };
  return [effective, update, own !== null, reset] as const;
}
