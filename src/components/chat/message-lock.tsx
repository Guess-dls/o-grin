import { useState } from "react";
import { EyeOff, Lock, LockOpen, Trash2, X } from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { Switch } from "@/components/ui/switch";

function Sheet({ onClose, children }: { onClose: () => void; children: React.ReactNode }) {
  return (
    <div className="fixed inset-0 z-30 flex items-end justify-center bg-foreground/30 animate-in fade-in" onClick={onClose}>
      <div onClick={(e) => e.stopPropagation()} className="w-full max-w-2xl rounded-t-3xl bg-background p-5 pb-[max(1.25rem,env(safe-area-inset-bottom))] shadow-soft animate-in slide-in-from-bottom duration-300">
        {children}
      </div>
    </div>
  );
}

export function LockSettings({ convId, locked, isAdmin, onChange, onClose }: {
  convId: string; locked: boolean; isAdmin: boolean; onChange: (v: boolean) => void; onClose: () => void;
}) {
  const [busy, setBusy] = useState(false);
  async function toggle(v: boolean) {
    setBusy(true);
    const prev = locked;
    onChange(v);
    const { error } = await supabase.rpc("set_messages_locked", { _conv: convId, _locked: v });
    setBusy(false);
    if (error) { onChange(prev); toast.error(error.code === "42501" ? "Seuls les administrateurs peuvent modifier ce réglage" : "Impossible de modifier le verrouillage"); }
  }
  return (
    <Sheet onClose={onClose}>
      <div className="mb-4 flex items-center justify-between">
        <h2 className="text-lg font-bold">Paramètres de la discussion</h2>
        <button onClick={onClose} aria-label="Fermer" className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-secondary"><X className="h-5 w-5" /></button>
      </div>
      <div className={`flex items-start gap-3 rounded-2xl p-4 transition-colors duration-300 ${locked ? "bg-primary/10" : "bg-card"}`}>
        <div className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-full transition-all duration-300 ${locked ? "scale-105 bg-primary text-primary-foreground" : "bg-secondary text-muted-foreground"}`}>
          {locked ? <Lock key="l" className="h-5 w-5 animate-in zoom-in" /> : <LockOpen key="u" className="h-5 w-5 animate-in zoom-in" />}
        </div>
        <div className="min-w-0 flex-1">
          <div className="flex items-center justify-between gap-3">
            <span className="font-semibold">Verrouillage des messages</span>
            <Switch checked={locked} disabled={!isAdmin || busy} onCheckedChange={toggle} aria-label="Verrouillage des messages" />
          </div>
          <p className="mt-1 flex items-center gap-1.5 text-sm text-muted-foreground"><Trash2 className="h-4 w-4" />{locked ? <Lock className="h-4 w-4 text-primary" /> : <LockOpen className="h-4 w-4" />}</p>
          {!isAdmin && <p className="mt-2 text-xs text-muted-foreground">Seuls les administrateurs peuvent modifier ce réglage.</p>}
        </div>
      </div>
    </Sheet>
  );
}

const EMOJIS = ["❤️", "👍", "😂", "🔥", "😮", "😢"];

export function MessageActions({ messageId, canDeleteForAll, locked, myReaction, onReact, onClose, onHidden, onDeleted, body }: {
  body?: string; messageId: string; canDeleteForAll: boolean; locked: boolean; myReaction?: string | undefined; onReact: (e: string) => void; onClose: () => void; onHidden: () => void; onDeleted: () => void;
}) {
  async function hide() {
    const { error } = await supabase.rpc("hide_message_for_me", { _msg: messageId });
    if (error) { toast.error("Impossible de supprimer"); return; }
    onHidden(); onClose();
  }
  async function delAll() {
    const { error } = await supabase.rpc("delete_message_for_everyone", { _msg: messageId });
    if (error) { toast.error(/locked/.test(error.message) ? "Les messages sont verrouillés dans cette discussion" : "Impossible de supprimer"); return; }
    onDeleted(); onClose();
  }
  const row = "flex w-full items-center gap-3 rounded-2xl px-4 py-3.5 text-left font-medium hover:bg-secondary disabled:opacity-50 disabled:hover:bg-transparent";
  return (
    <Sheet onClose={onClose}>
      <div className="mb-3 flex justify-around rounded-full bg-secondary p-1.5">
        {EMOJIS.map((e) => (
          <button key={e} onClick={() => onReact(e)} aria-label={`Réagir ${e}`} aria-pressed={myReaction === e}
            className={`grid h-11 w-11 place-items-center rounded-full text-2xl transition-transform hover:scale-110 active:scale-95 ${myReaction === e ? "bg-primary/20 ring-2 ring-primary" : ""}`}>{e}</button>
        ))}
      </div>
      {body && <button className={row} onClick={() => { if (!("speechSynthesis" in window)) { toast.error("Lecture vocale indisponible"); return; } const u = new SpeechSynthesisUtterance(body); u.lang = "fr-FR"; speechSynthesis.speak(u); }}>Écouter le message</button>}
      <button onClick={hide} className={row}><EyeOff className="h-5 w-5" /> Supprimer pour moi</button>
      {canDeleteForAll && (
        <button onClick={delAll} disabled={locked} className={`${row} text-destructive`}>
          {locked ? <Lock className="h-5 w-5" /> : <Trash2 className="h-5 w-5" />}
          <span className="flex-1">Supprimer pour tout le monde</span>
        </button>
      )}
          </Sheet>
  );
}
