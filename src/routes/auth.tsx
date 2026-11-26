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
  ArrowLeft,
  AtSign,
  Eye,
  EyeOff,
  Lock,
  Mail,
  MailCheck,
  Loader2,
  ShieldCheck,
  UserRoundPlus,
} from "lucide-react";

import logo from "@/assets/logo-fond-transparent.png";
import authIllustration from "@/assets/logo-fond-transparent.png";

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

  function changeMode(next: Mode) {
    setMode(next);
    setSent(null);
    setShow(false);
  }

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

        setSent("Vérifiez votre boîte mail pour confirmer votre compte.");
      } else {
        const { error } = await supabase.auth.resetPasswordForEmail(
          email,
          {
            redirectTo: `${window.location.origin}/reset-password`,
          }
        );

        if (error) throw error;

        setSent("Lien de réinitialisation envoyé par e-mail.");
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
      ? "Content de vous revoir !"
      : mode === "signup"
        ? "Rejoignez O'Grin"
        : "Mot de passe oublié ?";

  const subtitle =
    mode === "signin"
      ? "Connectez-vous à votre compte."
      : mode === "signup"
        ? "Créez votre compte gratuitement."
        : "Recevez un lien de réinitialisation.";

  return (
    <main className="relative flex min-h-dvh overflow-hidden bg-[#fffaf4] text-[#25233b]">

      {/* Background décoratif desktop */}
      <div className="pointer-events-none absolute inset-0 bg-gradient-to-br from-[#fff5e8] via-[#fffaf4] to-[#fff0df]" />

      <div className="pointer-events-none absolute -left-40 -top-40 h-[500px] w-[500px] rounded-full bg-orange-300/20 blur-[110px]" />

      <div className="pointer-events-none absolute -bottom-40 right-0 h-[500px] w-[500px] rounded-full bg-orange-200/30 blur-[120px]" />

      {/* Illustration */}
      <div className="pointer-events-none absolute inset-y-0 left-0 hidden w-[58%] lg:block">
        <img
          src={authIllustration}
          alt=""
          className="h-full w-full object-cover object-left"
        />
      </div>

      {/* Contenu */}
      <div className="relative z-10 flex min-h-dvh w-full items-center justify-center px-5 py-8 lg:ml-auto lg:w-[48%] lg:px-10">

        <div className="w-full max-w-[440px]">

          {/* Logo */}
          <div className="mb-7 flex flex-col items-center text-center">

            <div className="mb-2 flex h-[76px] w-[76px] items-center justify-center">
              <img
                src={logo}
                alt="O'Grin"
                className="h-full w-full object-contain"
              />
            </div>



            <div className="mt-4 h-1 w-12 rounded-full bg-gradient-to-r from-[#ff9a00] to-[#ff4b16]" />
          </div>

          {/* Carte */}
          <div className="rounded-[30px] border border-white bg-white/90 p-6 shadow-[0_25px_80px_rgba(180,91,25,0.12)] backdrop-blur-xl sm:p-8">

            {sent ? (
              <div className="animate-in fade-in zoom-in-95 py-6 text-center">

                <div className="mx-auto mb-5 flex h-16 w-16 items-center justify-center rounded-2xl bg-orange-50 text-[#f47716]">
                  <MailCheck className="h-8 w-8" />
                </div>

                <h2 className="text-xl font-extrabold">
                  E-mail envoyé !
                </h2>

                <p className="mt-3 text-sm leading-relaxed text-[#89818a]">
                  {sent}
                </p>

                <Button
                  variant="outline"
                  onClick={() => changeMode("signin")}
                  className="mt-7 h-12 w-full rounded-xl border-orange-200 text-[#ed650c] hover:bg-orange-50"
                >
                  Retour à la connexion
                </Button>
              </div>
            ) : (
              <>
                {/* Onglets */}
                {mode !== "forgot" && (
                  <div className="mb-7 flex rounded-2xl bg-[#f5f1ed] p-1.5">

                    <button
                      type="button"
                      onClick={() => changeMode("signin")}
                      className={`flex h-12 flex-1 items-center justify-center gap-2 rounded-xl text-sm font-bold transition-all ${
                        mode === "signin"
                          ? "bg-gradient-to-r from-[#ff9400] to-[#ff5017] text-white shadow-lg shadow-orange-500/20"
                          : "text-[#777080] hover:text-[#ef6b12]"
                      }`}
                    >
                      <Mail className="h-4 w-4" />
                      Connexion
                    </button>

                    <button
                      type="button"
                      onClick={() => changeMode("signup")}
                      className={`flex h-12 flex-1 items-center justify-center gap-2 rounded-xl text-sm font-bold transition-all ${
                        mode === "signup"
                          ? "bg-gradient-to-r from-[#ff9400] to-[#ff5017] text-white shadow-lg shadow-orange-500/20"
                          : "text-[#777080] hover:text-[#ef6b12]"
                      }`}
                    >
                      <UserRoundPlus className="h-4 w-4" />
                      Inscription
                    </button>
                  </div>
                )}

                {/* Titre */}
                <div className="mb-6">
                  {mode === "forgot" && (
                    <button
                      type="button"
                      onClick={() => changeMode("signin")}
                      className="mb-5 flex items-center gap-2 text-sm font-semibold text-[#ed6b12] hover:opacity-75"
                    >
                      <ArrowLeft className="h-4 w-4" />
                      Retour
                    </button>
                  )}

                  <h2 className="text-2xl font-extrabold tracking-tight text-[#282338]">
                    {title}
                  </h2>

                  <p className="mt-1.5 text-sm text-[#928b96]">
                    {subtitle}
                  </p>
                </div>

                {/* Formulaire */}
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
                        className="h-[54px] rounded-xl border-[#eee8e2] bg-[#fffdfa] pl-11 text-[#29243b] placeholder:text-[#aaa2ac] focus-visible:border-orange-300 focus-visible:ring-orange-200"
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
                      className="h-[54px] rounded-xl border-[#eee8e2] bg-[#fffdfa] pl-11 text-[#29243b] placeholder:text-[#aaa2ac] focus-visible:border-orange-300 focus-visible:ring-orange-200"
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
                        className="h-[54px] rounded-xl border-[#eee8e2] bg-[#fffdfa] pl-11 pr-12 text-[#29243b] placeholder:text-[#aaa2ac] focus-visible:border-orange-300 focus-visible:ring-orange-200"
                      />

                      <button
                        type="button"
                        aria-label={show ? "Masquer" : "Afficher"}
                        onClick={() => setShow((value) => !value)}
                        className="absolute right-4 top-1/2 -translate-y-1/2 text-[#a69da5] transition hover:text-[#f27614]"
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
                        onClick={() => changeMode("forgot")}
                        className="text-xs font-bold text-[#f06b13] transition hover:text-[#ff9500]"
                      >
                        Mot de passe oublié ?
                      </button>
                    </div>
                  )}

                  {/* Bouton principal */}
                  <Button
                    type="submit"
                    disabled={busy}
                    className="mt-3 h-[56px] w-full rounded-xl bg-gradient-to-r from-[#ff9500] to-[#ff4d16] text-sm font-extrabold text-white shadow-lg shadow-orange-500/25 transition-all hover:brightness-105 active:scale-[0.98] disabled:opacity-50"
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

                  {/* Bas du formulaire */}
                  {mode !== "forgot" && (
                    <div className="pt-3 text-center text-sm text-[#99919a]">

                      {mode === "signin" ? (
                        <>
                          Nouveau sur O'Grin ?{" "}
                          <button
                            type="button"
                            onClick={() => changeMode("signup")}
                            className="font-extrabold text-[#f06b13] hover:underline"
                          >
                            Créer un compte
                          </button>
                        </>
                      ) : (
                        <>
                          Déjà inscrit ?{" "}
                          <button
                            type="button"
                            onClick={() => changeMode("signin")}
                            className="font-extrabold text-[#f06b13] hover:underline"
                          >
                            Se connecter
                          </button>
                        </>
                      )}
                    </div>
                  )}
                </form>
              </>
            )}

            {/* Sécurité */}
            <div className="mt-7 flex items-center justify-center gap-2 border-t border-[#f2eee9] pt-5 text-xs font-medium text-[#89818a]">
              <ShieldCheck className="h-5 w-5 text-[#16b86a]" />
              Connexion sécurisée
            </div>
          </div>

          <p className="mt-6 text-center text-[11px] font-medium text-[#aaa0a0]">
            © {new Date().getFullYear()} O'Grin. Tous droits réservés.
          </p>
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
      <Icon className="pointer-events-none absolute left-3.5 top-1/2 z-10 h-5 w-5 -translate-y-1/2 text-[#aaa1a8]" />
      {children}
    </div>
  );
}