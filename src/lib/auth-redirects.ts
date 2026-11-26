export const DEFAULT_SIGNUP_REDIRECT_URL = "https://ogrin.mity.rest/";

/**
 * Adresse de retour des e-mails de confirmation d’inscription.
 * Définir VITE_SIGNUP_REDIRECT_URL pour la remplacer sans modifier le formulaire.
 */
export function resolveSignupRedirectUrl(configuredUrl?: string): string {
  const candidate = configuredUrl?.trim() || DEFAULT_SIGNUP_REDIRECT_URL;
  const url = new URL(candidate);
  const localHttp =
    url.protocol === "http:" && (url.hostname === "localhost" || url.hostname === "127.0.0.1");

  if (url.protocol !== "https:" && !localHttp) {
    throw new Error("L’adresse de validation doit utiliser HTTPS (ou HTTP en local).");
  }

  return url.toString();
}

export const SIGNUP_REDIRECT_URL = resolveSignupRedirectUrl(
  import.meta.env["VITE_SIGNUP_REDIRECT_URL"],
);
