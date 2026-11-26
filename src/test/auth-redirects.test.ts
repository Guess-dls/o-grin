import { describe, expect, it } from "vitest";

import {
  DEFAULT_SIGNUP_REDIRECT_URL,
  resolveSignupRedirectUrl,
  SIGNUP_REDIRECT_URL,
} from "@/lib/auth-redirects";

describe("Lien de validation des inscriptions", () => {
  it("utilise l’adresse O’Grin demandée par défaut", () => {
    expect(DEFAULT_SIGNUP_REDIRECT_URL).toBe("https://ogrin.mity.rest/");
    expect(SIGNUP_REDIRECT_URL).toBe("https://ogrin.mity.rest/");
    expect(resolveSignupRedirectUrl(" ")).toBe("https://ogrin.mity.rest/");
  });

  it("permet de choisir une autre adresse HTTPS", () => {
    expect(resolveSignupRedirectUrl(" https://communaute.example.org/bienvenue ")).toBe(
      "https://communaute.example.org/bienvenue",
    );
  });

  it("refuse les protocoles qui ne sont pas des adresses web sûres", () => {
    expect(() => resolveSignupRedirectUrl("javascript:alert(1)")).toThrow(
      "L’adresse de validation doit utiliser HTTPS",
    );
  });
});
