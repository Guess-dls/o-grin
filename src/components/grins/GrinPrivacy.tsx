import { useEffect, useState } from "react";
import { Bell, Check, X } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { Switch } from "@/components/ui/switch";
import { UserAvatar } from "@/components/Avatar";
import { grinNotifsOn, loadContacts, setGrinNotifs, type GrinProfile } from "./data";
import { Overlay } from "@/components/Overlay";

type Mode = "contacts" | "except" | "only";
const MODES: { v: Mode; label: string; hint: string }[] = [
  { v: "contacts", label: "Mes contacts", hint: "Tous mes contacts voient mes Grins" },
  { v: "except", label: "Contacts sauf…", hint: "Exclure certaines personnes" },
  { v: "only", label: "Partager uniquement avec…", hint: "Seules les personnes choisies" },
];

export function GrinPrivacy({ me, onClose }: { me: string; onClose: () => void }) {
  const [mode, setMode] = useState<Mode>("contacts");
  const [ids, setIds] = useState<string[]>([]);
  const [contacts, setContacts] = useState<GrinProfile[] | null>(null);
  const [notifs, setNotifs] = useState(false);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    setNotifs(grinNotifsOn());
    loadContacts(me).then(setContacts);
    supabase.from("grin_privacy").select("mode, user_ids").eq("user_id", me).maybeSingle().then(({ data }) => {
      if (data) { setMode(data.mode as Mode); setIds(data.user_ids); }
    });
  }, [me]);

  const toggleNotifs = async (on: boolean) => {
    if (on && typeof Notification !== "undefined" && Notification.permission !== "granted") {
      const p = await Notification.requestPermission();
      if (p !== "granted") { toast.error("Notifications refusées par le navigateur"); return; }
    }
    setGrinNotifs(on); setNotifs(on);
  };

  const save = async () => {
    setSaving(true);
    const { error } = await supabase.from("grin_privacy").upsert({ user_id: me, mode, user_ids: mode === "contacts" ? [] : ids, updated_at: new Date().toISOString() });
    setSaving(false);
    if (error) return void toast.error("Enregistrement impossible");
    toast.success("Confidentialité mise à jour");
    onClose();
  };

  return (
    <Overlay className="fixed inset-0 z-40 flex items-end bg-foreground/40 animate-in fade-in sm:items-center" onClick={onClose}>
      <div className="mx-auto flex max-h-[88dvh] w-full max-w-md flex-col rounded-t-3xl bg-card p-5 pb-[max(1.25rem,env(safe-area-inset-bottom))] animate-in slide-in-from-bottom-8 sm:rounded-3xl" onClick={(e) => e.stopPropagation()}>
        <div className="mb-4 flex items-center">
          <h2 className="flex-1 text-lg font-bold">Qui peut voir mes Grins</h2>
          <button onClick={onClose} aria-label="Fermer" className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-secondary"><X className="h-5 w-5" /></button>
        </div>
        <div className="space-y-2">
          {MODES.map((m) => (
            <button key={m.v} onClick={() => setMode(m.v)} className={`flex w-full items-center gap-3 rounded-2xl border p-3 text-left transition-colors ${mode === m.v ? "border-primary bg-primary/5" : "border-border"}`}>
              <span className={`flex h-5 w-5 items-center justify-center rounded-full border-2 ${mode === m.v ? "border-primary bg-primary" : "border-muted-foreground"}`}>
                {mode === m.v && <Check className="h-3 w-3 text-primary-foreground" strokeWidth={3} />}
              </span>
              <span><span className="block font-semibold">{m.label}</span><span className="text-xs text-muted-foreground">{m.hint}</span></span>
            </button>
          ))}
        </div>
        {mode !== "contacts" && (
          <div className="mt-4 min-h-0 flex-1 overflow-y-auto">
            <p className="mb-2 text-sm font-semibold">{mode === "except" ? "Masquer à" : "Partager avec"} ({ids.length})</p>
            {contacts?.length === 0 && <p className="text-sm text-muted-foreground">Aucun contact pour l'instant.</p>}
            {contacts?.map((c) => {
              const on = ids.includes(c.id);
              return (
                <label key={c.id} className="flex cursor-pointer items-center gap-3 rounded-xl px-2 py-2 hover:bg-secondary">
                  <UserAvatar name={c.display_name} url={c.avatar_url} size={36} />
                  <span className="flex-1 truncate text-sm font-medium">{c.display_name}</span>
                  <input type="checkbox" checked={on} onChange={() => setIds((p) => (on ? p.filter((x) => x !== c.id) : [...p, c.id]))} className="h-5 w-5 accent-[var(--primary)]" />
                </label>
              );
            })}
          </div>
        )}
        <div className="mt-4 flex items-center gap-3 rounded-2xl bg-secondary p-3">
          <Bell className="h-5 w-5 text-primary" />
          <span className="flex-1 text-sm font-medium">M'avertir des nouveaux Grins</span>
          <Switch checked={notifs} onCheckedChange={toggleNotifs} aria-label="Notifications Grin" />
        </div>
        <button onClick={save} disabled={saving} className="mt-4 h-12 rounded-2xl bg-primary font-semibold text-primary-foreground disabled:opacity-60">Enregistrer</button>
      </div>
    </Overlay>
  );
}
