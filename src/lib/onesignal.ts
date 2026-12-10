import { Capacitor } from "@capacitor/core";
import { getOneSignalIdentity } from "./onesignal-identity.functions";
import { ONESIGNAL_APP_ID } from "./onesignal-config";
import {
  registerOneSignalSubscription,
  unregisterOneSignalSubscription,
} from "./onesignal-subscription.functions";

type OneSignalSDK = typeof import("@onesignal/capacitor-plugin").default;

let sdkPromise: Promise<OneSignalSDK> | undefined;
let syncedUserId: string | null | undefined;
let sessionQueue: Promise<void> = Promise.resolve();
let registeredSubscriptionId: string | null = null;

export function isAndroidNativePush() {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === "android";
}

async function getOneSignal(): Promise<OneSignalSDK> {
  if (!sdkPromise) {
    sdkPromise = import("@onesignal/capacitor-plugin")
      .then(async ({ default: OneSignal }) => {
        await OneSignal.initialize(ONESIGNAL_APP_ID);
        await OneSignal.addUserJwtInvalidatedListener(async ({ externalId }) => {
          if (!externalId || externalId !== syncedUserId) return;
          try {
            const identity = await getOneSignalIdentity();
            if (identity.externalId !== externalId || syncedUserId !== externalId) return;
            await OneSignal.updateUserJwt(externalId, identity.jwt);
          } catch {
            console.error("OneSignal identity token refresh failed");
          }
        });
        OneSignal.Notifications.addEventListener("click", ({ notification }) => {
          const data = notification.additionalData;
          if (!data || typeof data !== "object") return;
          const value =
            ("conversationId" in data && data.conversationId) ||
            ("conversation_id" in data && data.conversation_id);
          if (
            typeof value === "string" &&
            /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)
          ) {
            window.location.assign(`/chat/${value}`);
          }
        });
        return OneSignal;
      })
      .catch((error: unknown) => {
        sdkPromise = undefined;
        throw error;
      });
  }
  return sdkPromise;
}

async function registerCurrentSubscription(OneSignal: OneSignalSDK) {
  const optedIn = await OneSignal.User.pushSubscription.getOptedInAsync();
  if (!optedIn) return;
  const subscriptionId = await OneSignal.User.pushSubscription.getIdAsync();
  if (!subscriptionId) return;
  await registerOneSignalSubscription({ data: { onesignalId: subscriptionId } });
  registeredSubscriptionId = subscriptionId;
}

async function unregisterCurrentSubscription(OneSignal: OneSignalSDK) {
  const subscriptionId =
    registeredSubscriptionId ??
    (await OneSignal.User.pushSubscription.getIdAsync());
  if (!subscriptionId) return;
  await unregisterOneSignalSubscription({
    data: { onesignalId: subscriptionId },
  });
  registeredSubscriptionId = null;
}

export function syncOneSignalSession(userId: string | null) {
  if (!isAndroidNativePush()) return Promise.resolve();
  const operation = sessionQueue.then(async () => {
    const OneSignal = await getOneSignal();
    if (syncedUserId === userId) return;
    if (userId) {
      if (syncedUserId && syncedUserId !== userId) await OneSignal.Notifications.clearAll();
      const identity = await getOneSignalIdentity();
      if (identity.externalId !== userId) {
        throw new Error("Authenticated user changed during OneSignal synchronization");
      }
      await OneSignal.login(identity.externalId, identity.jwt);
      await registerCurrentSubscription(OneSignal);
      syncedUserId = identity.externalId;
    } else {
      await OneSignal.Notifications.clearAll();
      await unregisterCurrentSubscription(OneSignal);
      await OneSignal.logout();
    }
    syncedUserId = userId;
  });
  sessionQueue = operation.catch(() => {});
  return operation;
}

export async function getNativePushStatus(userId: string) {
  await syncOneSignalSession(userId);
  const OneSignal = await getOneSignal();
  return {
    permission: await OneSignal.Notifications.hasPermission(),
    enabled: await OneSignal.User.pushSubscription.getOptedInAsync(),
  };
}

export async function setNativePushEnabled(userId: string, enabled: boolean) {
  await syncOneSignalSession(userId);
  const OneSignal = await getOneSignal();
  if (!enabled) {
    await unregisterCurrentSubscription(OneSignal);
    await OneSignal.User.pushSubscription.optOut();
    await OneSignal.Notifications.clearAll();
    return false;
  }

  const allowed =
    (await OneSignal.Notifications.hasPermission()) ||
    (await OneSignal.Notifications.requestPermission(false));
  if (!allowed) return false;

  await OneSignal.User.pushSubscription.optIn();
  await registerCurrentSubscription(OneSignal);
  return OneSignal.User.pushSubscription.getOptedInAsync();
}

export async function disconnectOneSignal() {
  if (!isAndroidNativePush()) return;
  const operation = sessionQueue.then(async () => {
    const OneSignal = await getOneSignal();
    await unregisterCurrentSubscription(OneSignal);
    await OneSignal.Notifications.clearAll();
    await OneSignal.logout();
    syncedUserId = null;
    registeredSubscriptionId = null;
  });
  sessionQueue = operation.catch(() => {});
  return operation;
}
