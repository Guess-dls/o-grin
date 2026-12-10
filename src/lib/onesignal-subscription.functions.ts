import { createServerFn } from "@tanstack/react-start";
import { z } from "zod";
import { requireSupabaseAuth } from "@/integrations/supabase/auth-middleware";

const subscriptionSchema = z.object({
  onesignalId: z
    .string()
    .trim()
    .regex(/^[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$/),
});

export const registerOneSignalSubscription = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input: unknown) => subscriptionSchema.parse(input))
  .handler(async ({ context, data }) => {
    const { data: subscriptionId, error } = await context.supabase.rpc(
      "register_onesignal_subscription" as never,
      { _onesignal_id: data.onesignalId } as never,
    );
    if (error) throw new Error("L'appareil n'a pas pu être enregistré");
    return { subscriptionId };
  });

export const unregisterOneSignalSubscription = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input: unknown) => subscriptionSchema.parse(input))
  .handler(async ({ context, data }) => {
    const { data: removed, error } = await context.supabase.rpc(
      "unregister_onesignal_subscription" as never,
      { _onesignal_id: data.onesignalId } as never,
    );
    if (error) throw new Error("L'appareil n'a pas pu être retiré");
    return { removed: removed === true };
  });
