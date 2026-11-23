import { useEffect, useState } from "react";
import { supabase } from "@/integrations/supabase/client";
import { readOfflineMedia, useOfflineUserId, writeOfflineMedia } from "@/lib/offline-store";

const signedCache = new Map<string, { url: string; expiresAt: number }>();

/** Resolves private media online and keeps an account-scoped copy for offline reads. */
export function usePrivateMedia(bucket: "avatars" | "attachments" | "grins", path: string | null | undefined, enabled = true, ttl = 3600) {
  const userId = useOfflineUserId();
  const [url, setUrl] = useState<string | null>(null);
  const [error, setError] = useState(false);

  useEffect(() => {
    let alive = true;
    let objectUrl: string | null = null;
    setUrl(null);
    setError(false);
    if (!path || !enabled) return;

    const cacheKey = `${bucket}:${path}`;
    const load = async () => {
      // Short-lived view-once media is deliberately never persisted.
      if (userId && ttl >= 600) {
        const blob = await readOfflineMedia(userId, bucket, path).catch(() => null);
        if (blob && alive) {
          objectUrl = URL.createObjectURL(blob);
          setUrl(objectUrl);
          return;
        }
      }

      if (!navigator.onLine) {
        if (alive) setError(true);
        return;
      }

      const hit = signedCache.get(cacheKey);
      if (hit && hit.expiresAt > Date.now()) {
        if (alive) setUrl(hit.url);
        return;
      }

      const { data, error: signError } = await supabase.storage.from(bucket).createSignedUrl(path, ttl);
      if (!alive) return;
      if (signError || !data) {
        setError(true);
        return;
      }
      setUrl(data.signedUrl);
      if (ttl >= 600) signedCache.set(cacheKey, { url: data.signedUrl, expiresAt: Date.now() + (ttl - 60) * 1000 });

      if (userId && ttl >= 600) {
        try {
          const response = await fetch(data.signedUrl);
          if (response.ok) await writeOfflineMedia(userId, bucket, path, await response.blob());
        } catch {
          // The online media remains usable even when its offline copy cannot be saved.
        }
      }
    };

    void load().catch(() => { if (alive) setError(true); });
    return () => {
      alive = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [bucket, path, enabled, ttl, userId]);

  return { url, error };
}
