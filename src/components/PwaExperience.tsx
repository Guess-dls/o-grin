import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { Download, Share, SquarePlus, WifiOff, LoaderCircle, CircleCheck } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogTitle, DialogDescription } from "@/components/ui/dialog";
import { registerAppWorker } from "@/lib/pwa-registration";
import { INSTALL_DELAY_MS, INSTALL_SNOOZE_KEY, INSTALL_SNOOZE_MS, isIOS, shouldOfferInstall } from "@/lib/pwa-policy";

interface InstallEvent extends Event {
  prompt(): Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}
const InstallContext = createContext({ openInstall: () => {}, installed: false });

export function InstallAppButton({ className }: { className?: string }) {
  const { openInstall, installed } = useContext(InstallContext);
  return <Button variant="ghost" className={className} onClick={openInstall}>
    {installed ? <CircleCheck /> : <Download />}{installed ? "Application installée" : "Installer l'application"}
  </Button>;
}

export function PwaExperience({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  const [installed, setInstalled] = useState(false);
  const [ios, setIos] = useState(false);
  const [safari, setSafari] = useState(false);
  const [prompt, setPrompt] = useState<InstallEvent | null>(null);
  const [instructions, setInstructions] = useState(false);
  const [busy, setBusy] = useState(false);
  const [offline, setOffline] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => {
    const display = window.matchMedia("(display-mode: standalone)");
    const runningStandalone = () => display.matches || !!(navigator as Navigator & { standalone?: boolean }).standalone;
    const apple = isIOS(navigator.userAgent, navigator.platform, navigator.maxTouchPoints);
    setIos(apple);
    setSafari(/Safari/i.test(navigator.userAgent) && !/CriOS|FxiOS|EdgiOS|OPiOS/i.test(navigator.userAgent));
    setInstalled(runningStandalone());
    setOffline(!navigator.onLine);
    let timer: ReturnType<typeof setTimeout> | undefined;
    const offer = () => {
      if (timer) clearTimeout(timer);
      timer = setTimeout(() => {
        let until = 0;
        try { until = Number(localStorage.getItem(INSTALL_SNOOZE_KEY)); } catch { /* storage optional */ }
        if (shouldOfferInstall(runningStandalone(), until, Date.now()) && navigator.onLine && document.visibilityState === "visible") setOpen(true);
      }, INSTALL_DELAY_MS);
    };
    const beforeInstall = (event: Event) => {
      if (apple) return;
      event.preventDefault();
      setPrompt(event as InstallEvent);
      offer();
    };
    const complete = () => {
      // Only a browser event or actual standalone launch marks installation complete.
      setInstalled(true); setOpen(false); setPrompt(null);
    };
    const modeChanged = () => { setInstalled(runningStandalone()); if (runningStandalone()) setOpen(false); };
    const online = () => setOffline(false);
    const disconnected = () => setOffline(true);
    window.addEventListener("beforeinstallprompt", beforeInstall);
    window.addEventListener("appinstalled", complete);
    window.addEventListener("online", online);
    window.addEventListener("offline", disconnected);
    display.addEventListener("change", modeChanged);
    offer();
    void registerAppWorker().catch(() => { /* online app remains available; no fake offline success */ });
    return () => {
      if (timer) clearTimeout(timer);
      window.removeEventListener("beforeinstallprompt", beforeInstall);
      window.removeEventListener("appinstalled", complete);
      window.removeEventListener("online", online);
      window.removeEventListener("offline", disconnected);
      display.removeEventListener("change", modeChanged);
    };
  }, []);

  function later() {
    try { localStorage.setItem(INSTALL_SNOOZE_KEY, String(Date.now() + INSTALL_SNOOZE_MS)); } catch { /* optional */ }
    setOpen(false);
  }
  async function install() {
    if (ios || !prompt) { setInstructions(true); return; }
    setBusy(true); setError("");
    try {
      await prompt.prompt();
      const choice = await prompt.userChoice;
      setPrompt(null);
      if (choice.outcome === "dismissed") later();
      else setOpen(false); // Accepted is NOT proof of a finished installation.
    } catch { setError("L’installation n’a pas démarré. Réessayez depuis le menu du navigateur."); setInstructions(true); }
    finally { setBusy(false); }
  }
  return <InstallContext.Provider value={{ installed, openInstall: () => {
    if (installed) return;
    setInstructions(false); setError(""); setOpen(true);
  } }}>
    {offline && <div role="status" className="pwa-network-banner flex items-center justify-center gap-2 bg-secondary px-4 py-2 text-center text-sm text-secondary-foreground"><WifiOff className="h-4 w-4 shrink-0" />Hors connexion · Contenus chargés disponibles · Les messages seront envoyés au retour du réseau</div>}
    {children}
    <Dialog open={open && !installed} onOpenChange={(value) => { if (!value) later(); }}>
      <DialogContent className="w-[calc(100%-2rem)] max-w-sm max-h-[85dvh] overflow-y-auto rounded-3xl border-border bg-card p-7 text-center shadow-warm motion-reduce:animate-none">
        <img src="/icons/icon-192.png" width="80" height="80" alt="Logo O'Grin" className="mx-auto rounded-2xl" />
        <p className="font-display text-xl font-bold text-primary">O'Grin</p>
        <DialogTitle className="text-2xl leading-tight">Installez notre application !</DialogTitle>
        <DialogDescription className="leading-relaxed">Profitez d'une expérience plus rapide, fluide et pratique directement depuis votre téléphone.</DialogDescription>
        {instructions && <div className="space-y-4 border-y border-border py-4 text-left text-sm" aria-label="Instructions d'installation">
          {ios ? <>
            {!safari && <p className="text-muted-foreground">Ouvrez d’abord cette page dans Safari.</p>}
            <div className="flex items-center gap-3"><span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-secondary text-primary"><Share aria-hidden="true" /></span><p><strong>1.</strong> Ouvrez le menu <strong>Partager</strong> de Safari.</p></div>
            <div className="flex items-center gap-3"><span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-secondary text-primary"><SquarePlus aria-hidden="true" /></span><p><strong>2.</strong> Sélectionnez <strong>Ajouter à l'écran d'accueil</strong>, puis <strong>Ajouter</strong>.</p></div>
          </> : <p>Ouvrez le menu de votre navigateur, puis choisissez <strong>Installer l’application</strong> ou <strong>Ajouter à l’écran d’accueil</strong>. Si cette option est absente, essayez Chrome ou Edge sur le site publié en HTTPS.</p>}
        </div>}
        {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
        <Button onClick={() => void install()} disabled={busy} className="h-12 w-full rounded-xl">{busy ? <LoaderCircle className="animate-spin" /> : ios ? <Share /> : <Download />}{instructions ? "VOIR LES INSTRUCTIONS" : "INSTALLER MAINTENANT"}</Button>
        <Button variant="ghost" className="h-11 w-full rounded-xl" onClick={later}>PLUS TARD</Button>
      </DialogContent>
    </Dialog>
  </InstallContext.Provider>;
}