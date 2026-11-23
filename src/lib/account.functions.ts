import { createServerFn } from "@tanstack/react-start";
import { requireSupabaseAuth } from "@/integrations/supabase/auth-middleware";
import { deletionSchema } from "./settings-schema";

export const deleteMyAccount = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .inputValidator((input) => deletionSchema.parse(input))
  .handler(async ({ context }) => {
    const { data: allowed, error: assuranceError } =
      await context.supabase.rpc("settings_assurance_ok");
    if (assuranceError || !allowed) return { ok: false };
    const { supabaseAdmin } = await import("@/integrations/supabase/client.server");
    const { error } = await supabaseAdmin.auth.admin.deleteUser(context.userId);
    if (error) {
      console.error("account deletion failed", error.message);
      return { ok: false };
    }
    return { ok: true };
  });
