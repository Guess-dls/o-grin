
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useEffect, useState, type FormEvent } from "react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { useSession } from "@/lib/auth";
import { SITE_URL, SOCIAL_IMAGE_ALT, SOCIAL_IMAGE_URL } from "@/lib/seo";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  ArrowRight,
  AtSign,
  Eye,
  EyeOff,
  Lock,
  Mail,
  MailCheck,
  Loader2,
  ShieldCheck,
  X,
} from "lucide-react";

// Remplace ce chemin par celui de ton logo.
import logo from "@/assets/logo-fond-transparent.png";

export const Route = createFileRoute("/auth")({
  ssr: false,
  staticData: { sitemap: false },
  head: () => ({
    meta: [
      { name: "robots", content: "noindex, nofollow" },
      { property: "og:type", content: "website" },
      { property: "og:url", content: `${SITE_URL}/auth` },
      { property: "og:image", content: SOCIAL_IMAGE_URL },
      { property: "og:image:width", content: "1200" },
      { property: "og:image:height", content: "630" },
      { property: "og:image:alt", content: SOCIAL_IMAGE_ALT },
      { name: "twitter:card", content: "summary_large_image" },
      { name: "twitter:title", content: "Connexion — O'Grin" },
      { name: "twitter:description", content: "Connectez-vous ou créez votre compte O'Grin." },
      { name: "twitter:image", content: SOCIAL_IMAGE_URL },
      { name: "twitter:image:alt", content: SOCIAL_IMAGE_ALT },
      { title: "Connexion — O'Grin" },
      {
        name: "description",
        content: "Connectez-vous ou créez votre compte O'Grin.",
      },
      { property: "og:title", content: "Connexion — O'Grin" },
      {
        property: "og:description",
        content: "Connectez-vous ou créez votre compte O'Grin.",
      },
    ],
  }),
  component: AuthPage,
});

type Mode = "signin" | "signup" | "forgot";

function AuthPage() {
  const { session } = useSession();
  const navigate = useNavigate();

  const [mode, setMode] = useState<Mode>("signin");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [username, setUsername] = useState("");
  const [busy, setBusy] = useState(false);
  const [show, setShow] = useState(false);
  const [sent, setSent] = useState<string | null>(null);

  useEffect(() => {
    if (session) navigate({ to: "/chats", replace: true });
  }, [session, navigate]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);

    try {
      if (mode === "signin") {
        const { error } = await supabase.auth.signInWithPassword({
          email,
          password,
        });

        if (error) throw error;
      } else if (mode === "signup") {
        if (!/^[a-zA-Z0-9_]{3,20}$/.test(username)) {
          throw new Error(
            "Identifiant : 3 à 20 lettres, chiffres ou _"
          );
        }

        const { error } = await supabase.auth.signUp({
          email,
          password,
          options: {
            emailRedirectTo: window.location.origin,
            data: {
              username: username.toLowerCase(),
              display_name: username,
            },
          },
        });

        if (error) throw error;

        setSent("Vérifiez votre e-mail pour confirmer votre compte.");
      } else {
        const { error } = await supabase.auth.resetPasswordForEmail(
          email,
          {
            redirectTo: `${window.location.origin}/reset-password`,
          }
        );

        if (error) throw error;

        setSent("Lien de réinitialisation envoyé.");
      }
    } catch (error) {
      toast.error(
        error instanceof Error ? error.message : "Une erreur est survenue"
      );
    } finally {
      setBusy(false);
    }
  }

  const title =
    mode === "signin"
      ? "Bon retour !"
      : mode === "signup"
        ? "Rejoignez-nous"
        : "Mot de passe oublié ?";

  const subtitle =
    mode === "signin"
      ? "Connectez-vous pour retrouver votre communauté."
      : mode === "signup"
        ? "Créez votre compte et partagez votre univers."
        : "Nous vous enverrons un lien pour réinitialiser votre mot de passe.";

  return (
    <main className="relative flex min-h-dvh items-center justify-center overflow-hidden bg-background px-5 py-10 text-foreground">
      {/* Background decoration */}
      <div className="pointer-events-none absolute -left-32 -top-32 h-80 w-80 rounded-full bg-primary/[0.09] blur-[100px]" />
      <div className="pointer-events-none absolute -bottom-40 -right-32 h-96 w-96 rounded-full bg-primary/[0.07] blur-[110px]" />

      <div className="relative z-10 mx-auto w-full max-w-md">
        {/* Logo */}
        <div className="mb-9 flex flex-col items-center text-center">
          <div className="mb-5 flex h-24 w-24 items-center justify-center overflow-hidden rounded-[28px] border border-foreground/10 bg-foreground/[0.04] shadow-2xl shadow-primary/10">
            <img
              src={logo}
              alt="Logo O'Grin"
              className="h-full w-full object-contain p-2"
            />
          </div>

          <p className="text-xs font-bold uppercase tracking-[0.3em] text-primary">
            Bienvenue sur O'Grin
          </p>

          <p className="mt-2 text-sm text-foreground/45">
            Plus qu'un réseau, une communauté.
          </p>
        </div>

        {/* Heading */}
        <div className="mb-6">
          <h1 className="text-3xl font-extrabold tracking-tight">
            {title}
          </h1>
          <p className="mt-2 text-sm leading-relaxed text-foreground/45">
            {subtitle}
          </p>
        </div>

        {/* Form card */}
        <div className="rounded-[28px] border border-foreground/[0.08] bg-card/95 p-6 shadow-2xl shadow-foreground/40 backdrop-blur-xl sm:p-7">
          {sent ? (
            <div className="py-5 text-center animate-in fade-in zoom-in-95">
              <div className="mx-auto mb-5 flex h-16 w-16 items-center justify-center rounded-2xl border border-primary/20 bg-primary/10">
                <MailCheck className="h-8 w-8 text-primary" />
              </div>

              <h2 className="text-xl font-bold">Vérifiez votre e-mail</h2>
              <p className="mt-3 text-sm leading-relaxed text-foreground/50">
                {sent}
              </p>

              <Button
                variant="outline"
                onClick={() => {
                  setSent(null);
                  setMode("signin");
                }}
                className="mt-6 h-11 w-full rounded-xl border-foreground/10 bg-foreground/[0.04] text-foreground hover:bg-foreground/10"
              >
                Retour à la connexion
              </Button>
            </div>
          ) : (
            <>
              <div className="mb-6">
                <h2 className="text-xl font-bold">{title}</h2>
                <p className="mt-1 text-xs text-foreground/35">
                  Vos informations restent protégées.
                </p>
              </div>

              <form onSubmit={submit} className="space-y-4">
                {mode === "signup" && (
                  <Field icon={AtSign}>
                    <Input
                      aria-label="Nom d'utilisateur"
                      placeholder="Nom d'utilisateur"
                      value={username}
                      onChange={(event) =>
                        setUsername(event.target.value)
                      }
                      required
                      className="h-12 rounded-xl border-foreground/10 bg-foreground/[0.04] pl-11 text-foreground placeholder:text-foreground/30 focus-visible:ring-primary/40"
                    />
                  </Field>
                )}

                <Field icon={Mail}>
                  <Input
                    aria-label="E-mail"
                    type="email"
                    placeholder="Adresse e-mail"
                    autoComplete="email"
                    value={email}
                    onChange={(event) =>
                      setEmail(event.target.value)
                    }
                    required
                    className="h-12 rounded-xl border-foreground/10 bg-foreground/[0.04] pl-11 text-foreground placeholder:text-foreground/30 focus-visible:ring-primary/40"
                  />
                </Field>

                {mode !== "forgot" && (
                  <Field icon={Lock}>
                    <Input
                      aria-label="Mot de passe"
                      type={show ? "text" : "password"}
                      placeholder="Mot de passe"
                      minLength={8}
                      autoComplete={
                        mode === "signup"
                          ? "new-password"
                          : "current-password"
                      }
                      value={password}
                      onChange={(event) =>
                        setPassword(event.target.value)
                      }
                      required
                      className="h-12 rounded-xl border-foreground/10 bg-foreground/[0.04] pl-11 pr-12 text-foreground placeholder:text-foreground/30 focus-visible:ring-primary/40"
                    />

                    <button
                      type="button"
                      aria-label={show ? "Masquer" : "Afficher"}
                      onClick={() => setShow((value) => !value)}
                      className="absolute right-3 top-1/2 -translate-y-1/2 text-foreground/35 transition hover:text-primary"
                    >
                      {show ? (
                        <EyeOff className="h-5 w-5" />
                      ) : (
                        <Eye className="h-5 w-5" />
                      )}
                    </button>
                  </Field>
                )}

                {mode === "signin" && (
                  <div className="text-right">
                    <button
                      type="button"
                      className="text-xs font-semibold text-primary transition hover:text-primary"
                      onClick={() => setMode("forgot")}
                    >
                      Mot de passe oublié ?
                    </button>
                  </div>
                )}

                <Button
                  type="submit"
                  disabled={busy}
                  className="mt-2 h-12 w-full rounded-xl bg-gradient-to-r from-primary to-primary text-sm font-bold text-primary-foreground shadow-lg shadow-primary/20 transition hover:brightness-110 active:scale-[0.98] disabled:opacity-50"
                >
                  {busy ? (
                    <Loader2 className="h-5 w-5 animate-spin" />
                  ) : (
                    <>
                      {mode === "signin"
                        ? "Se connecter"
                        : mode === "signup"
                          ? "Créer mon compte"
                          : "Envoyer le lien"}
                      <ArrowRight className="ml-2 h-5 w-5" />
                    </>
                  )}
                </Button>

                <div className="pt-3 text-center text-sm text-foreground/40">
                  {mode === "signin" ? (
                    <>
                      Pas encore de compte ?{" "}
                      <button
                        type="button"
                        className="font-bold text-primary hover:text-primary"
                        onClick={() => setMode("signup")}
                      >
                        S'inscrire
                      </button>
                    </>
                  ) : (
                    <>
                      Déjà membre ?{" "}
                      <button
                        type="button"
                        className="font-bold text-primary hover:text-primary"
                        onClick={() => setMode("signin")}
                      >
                        Se connecter
                      </button>
                    </>
                  )}
                </div>
              </form>
            </>
          )}
        </div>

        {/* Footer */}
        <div className="mt-7 flex items-center justify-center gap-2 text-[11px] text-foreground/30">
          <ShieldCheck className="h-4 w-4 text-primary/70" />
          <span>Connexion sécurisée</span>
          <span className="mx-1 text-foreground/15">•</span>
          <span>O'Grin</span>
        </div>
      </div>
    </main>
  );
}

function Field({
  icon: Icon,
  children,
}: {
  icon: typeof Mail;
  children: React.ReactNode;
}) {
  return (
    <div className="relative">
      <Icon className="pointer-events-none absolute left-3.5 top-1/2 z-10 h-5 w-5 -translate-y-1/2 text-foreground/35" />
      {children}
    </div>
  );
}
