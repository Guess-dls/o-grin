import { createServerFn } from "@tanstack/react-start";
import { requireSupabaseAuth } from "@/integrations/supabase/auth-middleware";
import { ONESIGNAL_APP_ID } from "./onesignal-config";

export const getOneSignalIdentity = createServerFn({ method: "POST" })
  .middleware([requireSupabaseAuth])
  .handler(async ({ context }) => {
    const { data: allowed, error } = await context.supabase.rpc("settings_assurance_ok");
    if (error || !allowed) throw new Error("Vérification de votre identité requise");

    const privateKey = process.env["ONESIGNAL_IDENTITY_VERIFICATION_SECRET"];
    if (!privateKey) throw new Error("Notifications natives indisponibles");

    const externalId = context.userId;
    const { createOneSignalIdentityJwt } = await import("./onesignal-identity.server");
    const jwt = await createOneSignalIdentityJwt(externalId, privateKey, ONESIGNAL_APP_ID);
    return { externalId, jwt };
  });
