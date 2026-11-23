import { createServerFn } from "@tanstack/react-start";
import { requireSupabaseAuth } from "@/integrations/supabase/auth-middleware";

export const translateText = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input: { text: string; target: string }) => {
    if (typeof input.text !== "string" || !input.text.trim() || input.text.length > 4000) throw new Error("Texte invalide");
    if (typeof input.target !== "string" || input.target.length > 40) throw new Error("Langue invalide");
    return input;
  })
  .handler(async ({ data }) => {
    const apiKey = process.env["LOVABLE_API_KEY"];
    if (!apiKey) return { text: null, error: "Traduction indisponible" };
    const { createOpenAI } = await import("@ai-sdk/openai");
    const { streamText } = await import("ai");
    let runId: string | undefined;
    const provider = createOpenAI({
      baseURL: "https://ai.gateway.lovable.dev/v1",
      apiKey,
      headers: { "Lovable-API-Key": apiKey, "X-Lovable-AIG-SDK": "vercel-ai-sdk" },
      fetch: async (input, init) => {
        const h = new Headers(init?.headers);
        if (runId) h.set("X-Lovable-AIG-Run-ID", runId);
        const r = await fetch(input, { ...init, headers: h });
        runId ??= r.headers.get("X-Lovable-AIG-Run-ID") ?? undefined;
        return r;
      },
    });
    try {
      const result = streamText({
        model: provider.responses("openai/gpt-6-astra"),
        system: `You are a chat message translator. Detect the language of the user's message and translate it into ${data.target}. If it is already in ${data.target}, return it unchanged. Keep emojis, tone and formatting. Output ONLY the translated message, nothing else.`,
        messages: [{ role: "user", content: data.text }],
        providerOptions: {
          openai: { forceReasoning: true, reasoningEffort: "low", reasoningSummary: "auto", store: false, include: ["reasoning.encrypted_content"] },
        },
      });
      const out = (await result.text).trim();
      return { text: out || null, error: out ? null : "Traduction impossible" };
    } catch (e) {
      console.error("translate failed", e);
      const status = (e as { statusCode?: number }).statusCode;
      return { text: null, error: status === 402 ? "Crédits IA épuisés" : status === 429 ? "Trop de demandes, réessayez" : "Traduction impossible" };
    }
  });
