import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { useNavigate } from "@tanstack/react-router";
import type { Session } from "@supabase/supabase-js";
import { Loader2, LogOut, ShieldAlert, ShieldCheck } from "lucide-react";
import { supabase } from "@/integrations/supabase/client";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { clearOfflineUser, OfflineUserProvider, readOfflineSnapshot, writeOfflineSnapshot } from "@/lib/offline-store";
import { disconnectOneSignal } from "@/lib/onesignal";

// Browser-only cache so moving between screens doesn't flash the splash screen again.
let knownSession: Session | null | undefined;
const verifiedUsers = new Set<string>();

export function useSession() {
  const [session, setSession] = useState<Session | null>(() => knownSession ?? null);
  const [loading, setLoading] = useState(() => knownSession === undefined);
  useEffect(() => {
    let previousUser = "";
    const { data } = supabase.auth.onAuthStateChange((_e, s) => {
      if (previousUser && previousUser !== (s?.user.id ?? "")) void clearOfflineUser(previousUser).catch(() => {});
      previousUser = s?.user.id ?? "";
      if (!s) verifiedUsers.clear();
      knownSession = s;
      setSession(s);
      setLoading(false);
    });
    supabase.auth.getSession().then(({ data }) => {
      if (previousUser && previousUser !== (data.session?.user.id ?? "")) void clearOfflineUser(previousUser).catch(() => {});
      previousUser = data.session?.user.id ?? "";
      knownSession = data.session;
      setSession(data.session);
      setLoading(false);
    });
    return () => data.subscription.unsubscribe();
  }, []);
  return { session, loading };
}

/* ------------------------------------------------------------------ */
/*  Briques visuelles partagées                                        */
/* ------------------------------------------------------------------ */

/** Fond chaleureux commun à tous les écrans de transition (respecte les zones sûres mobiles). */
function AuthShell({ children }: { children: ReactNode }) {
  return (
    <div className="relative isolate flex min-h-dvh items-center justify-center overflow-hidden bg-background px-5 pt-[max(2.5rem,env(safe-area-inset-top))] pb-[max(2.5rem,env(safe-area-inset-bottom))]">
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -left-24 -top-24 -z-10 h-72 w-72 rounded-full bg-primary/15 blur-3xl"
      />
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -bottom-28 -right-20 -z-10 h-80 w-80 rounded-full bg-primary/10 blur-3xl"
      />
      {children}
    </div>
  );
}

function Brand({ size = 56 }: { size?: number }) {
  return (
    <div className="flex items-center gap-3">
      <img src="/icons/icon-192.png" width={size} height={size} alt="" className="rounded-2xl shadow-md" />
      <span className="font-display text-3xl font-bold tracking-tight text-primary">O'Grin</span>
    </div>
  );
}

function IconBadge({ tone, children }: { tone: "primary" | "destructive"; children: ReactNode }) {
  const styles = tone === "primary" ? "bg-primary/10 text-primary" : "bg-destructive/10 text-destructive";
  return (
    <div aria-hidden="true" className={`mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl ${styles}`}>
      {children}
    </div>
  );
}

function SecurityCard({ children }: { children: ReactNode }) {
  return (
    <AuthShell>
      <main className="w-full max-w-sm">
        <div className="mb-6 flex justify-center">
          <Brand size={44} />
        </div>
        <section className="rounded-3xl border bg-card p-6 text-card-foreground shadow-lg sm:p-8">{children}</section>
      </main>
    </AuthShell>
  );
}

/* ------------------------------------------------------------------ */
/*  Splash                                                             */
/* ------------------------------------------------------------------ */

export function Splash() {
  return (
    <AuthShell>
      <div role="status" aria-label="Chargement d’O’Grin" className="flex flex-col items-center gap-6">
        <img
          src="/icons/icon-192.png"
          width={96}
          height={96}
          alt=""
          className="animate-pulse rounded-[1.75rem] shadow-xl motion-reduce:animate-none"
        />
        <span className="font-display text-4xl font-bold tracking-tight text-primary">O'Grin</span>
        <Loader2 aria-hidden="true" className="h-6 w-6 animate-spin text-primary motion-reduce:animate-none" />
      </div>
    </AuthShell>
  );
}

/* ------------------------------------------------------------------ */
/*  Garde d’authentification                                           */
/* ------------------------------------------------------------------ */

export function RequireAuth({ children }: { children: (session: Session) => ReactNode }) {
  const { session, loading } = useSession();
  const navigate = useNavigate();
  useEffect(() => {
    if (!loading && !session) navigate({ to: "/auth", replace: true });
  }, [loading, session, navigate]);
  if (loading || !session) return <Splash />;
  return <TwoStepGate session={session}><OfflineUserProvider userId={session.user.id}>{children(session)}</OfflineUserProvider></TwoStepGate>;
}

type OfflineGate = { passed: boolean; expiresAt: number };

function TwoStepGate({ session, children }: { session: Session; children: ReactNode }) {
  const [factor, setFactor] = useState<string | null>(null);
  const [checking, setChecking] = useState(() => !verifiedUsers.has(session.user.id));
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const [codeError, setCodeError] = useState(false);
  useEffect(() => {
    let alive = true;
    const userId = session.user.id;
    const expiresAt = session.expires_at ? session.expires_at * 1000 : Date.now() + 12 * 60 * 60 * 1000;
    async function check() {
      const { data, error } = await supabase.auth.mfa.getAuthenticatorAssuranceLevel();
      if (!alive) return;
      if (error) {
        // Offline access is allowed only after this device already passed the session's MFA gate.
        const gate = !navigator.onLine
          ? await readOfflineSnapshot<OfflineGate>(userId, "mfa-gate").catch(() => null)
          : null;
        if (!gate?.passed || gate.expiresAt <= Date.now()) setError(true);
        setChecking(false);
        return;
      }
      const needsFactor = data?.nextLevel === "aal2" && data.currentLevel !== "aal2";
      await writeOfflineSnapshot<OfflineGate>(userId, "mfa-gate", { passed: !needsFactor, expiresAt }).catch(() => {});
      if (!alive) return;
      if (needsFactor) {
        verifiedUsers.delete(userId);
        setChecking(true);
        const r = await supabase.auth.mfa.listFactors();
        if (!alive) return;
        const f = r.data?.totp.find((x) => x.status === "verified");
        if (f) setFactor(f.id);
        else setError(true);
      } else verifiedUsers.add(userId);
      setChecking(false);
    }
    void check();
    return () => {
      alive = false;
    };
  }, [session]);
  async function verify(e: FormEvent) {
    e.preventDefault();
    if (!factor) return;
    setBusy(true);
    setCodeError(false);
    const { error } = await supabase.auth.mfa.challengeAndVerify({ factorId: factor, code });
    setBusy(false);
    if (error) {
      setCodeError(true);
      setCode("");
    } else {
      const expiresAt = session.expires_at ? session.expires_at * 1000 : Date.now() + 12 * 60 * 60 * 1000;
      await writeOfflineSnapshot<OfflineGate>(session.user.id, "mfa-gate", { passed: true, expiresAt }).catch(() => {});
      verifiedUsers.add(session.user.id);
      setFactor(null);
    }
  }

  if (checking) return <Splash />;

  if (error)
    return (
      <SecurityCard>
        <IconBadge tone="destructive">
          <ShieldAlert className="h-7 w-7" />
        </IconBadge>
        <h1 className="text-center font-display text-2xl font-bold">Vérification indisponible</h1>
        <p className="mt-2 text-center text-sm text-muted-foreground">
          Nous n’avons pas pu confirmer votre identité. Reconnectez-vous avant de continuer.
        </p>
        <Button
          className="mt-6 h-12 w-full gap-2"
          onClick={async () => {
            try {
              await disconnectOneSignal();
              const { error } = await supabase.auth.signOut({ scope: "local" });
              if (error) throw error;
            } catch {
              return;
            }
          }}
        >
          <LogOut aria-hidden="true" className="h-4 w-4" />
          Se déconnecter
        </Button>
      </SecurityCard>
    );

  if (factor)
    return (
      <SecurityCard>
        <IconBadge tone="primary">
          <ShieldCheck className="h-7 w-7" />
        </IconBadge>
        <h1 className="text-center font-display text-2xl font-bold">Vérification en deux étapes</h1>
        <p className="mt-2 text-center text-sm text-muted-foreground">
          Saisissez le code à 6 chiffres affiché dans votre application d’authentification.
        </p>
        <form onSubmit={verify} className="mt-6 space-y-4" noValidate>
          <div className="space-y-2">
            <label htmlFor="mfa-code" className="text-sm font-medium">
              Code de sécurité
            </label>
            <Input
              id="mfa-code"
              autoFocus
              inputMode="numeric"
              autoComplete="one-time-code"
              pattern="\d{6}"
              maxLength={6}
              placeholder="······"
              value={code}
              aria-invalid={codeError}
              aria-describedby={codeError ? "mfa-code-error" : undefined}
              className="h-14 text-center font-mono text-2xl tracking-[0.5em]"
              onChange={(e) => {
                setCode(e.target.value.replace(/\D/g, "").slice(0, 6));
                if (codeError) setCodeError(false);
              }}
            />
            {codeError && (
              <p id="mfa-code-error" role="alert" className="text-sm text-destructive">
                Code invalide ou expiré. Vérifiez-le et réessayez.
              </p>
            )}
          </div>
          <Button className="h-12 w-full" disabled={busy || !/^\d{6}$/.test(code)}>
            {busy ? (
              <>
                <Loader2 aria-hidden="true" className="mr-2 h-4 w-4 animate-spin motion-reduce:animate-none" />
                Vérification…
              </>
            ) : (
              "Vérifier"
            )}
          </Button>
        </form>
        <Button
          variant="ghost"
          className="mt-3 h-11 w-full gap-2 text-muted-foreground"
          onClick={async () => {
            try {
              await disconnectOneSignal();
              const { error } = await supabase.auth.signOut({ scope: "local" });
              if (error) throw error;
            } catch {
              return;
            }
          }}
        >
          <LogOut aria-hidden="true" className="h-4 w-4" />
          Se déconnecter
        </Button>
      </SecurityCard>
    );

  return <>{children}</>;
}