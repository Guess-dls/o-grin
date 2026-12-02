import { createServerFn } from "@tanstack/react-start";
import { requireSupabaseAuth } from "@/integrations/supabase/auth-middleware";
import { pushSubscriptionSchema } from "./notification-policy";
import { z } from "zod";

export const getPushPublicKey = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .handler(async ({ context }) => {
    const { data } = await context.supabase.rpc("settings_assurance_ok");
    if (!data) throw new Error("Vérification de votre identité requise");
    const seed = process.env['WEB_PUSH_SIGNING_SEED'];
    if (!seed) throw new Error("Notifications indisponibles");
    const { derivePushKeys } = await import("./push-keys");
    return (await derivePushKeys(seed)).publicKey;
  });

export const savePushSubscription = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input: unknown) => pushSubscriptionSchema.parse(input))
  .handler(async ({ context, data }) => {
    const { error } = await context.supabase.from("push_subscriptions").upsert({
      user_id: context.userId, endpoint: data.endpoint, p256dh: data.keys.p256dh, auth: data.keys.auth,
    }, { onConflict: "endpoint" });
    if (error) throw new Error("Cet appareil n’a pas pu être enregistré");
    return { success: true, userId: context.userId };
  });

export const removePushSubscription = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input: unknown) => z.object({ endpoint: z.string().max(2048) }).parse(input))
  .handler(async ({ context, data }) => {
    const { error } = await context.supabase.from("push_subscriptions").delete()
      .eq("user_id", context.userId).eq("endpoint", data.endpoint);
    if (error) throw new Error("Désactivation impossible");
    return { success: true };
  });