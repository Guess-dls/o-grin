
import { supabase } from "@/integrations/supabase/client";
import {
  activeGrinGroups,
  readOfflineSnapshot,
  writeOfflineSnapshot,
} from "@/lib/offline-store";
import { usePrivateMedia } from "@/lib/offline-media";

export type GrinProfile = {
  id: string;
  username: string;
  display_name: string;
  avatar_url: string | null;
};

export type Grin = {
  id: string;
  author_id: string;
  kind: "image" | "video" | "text";
  media_path: string | null;
  body: string;
  bg: string;
  text_color: string;
  created_at: string;
  expires_at: string;
};

export type GrinGroup = {
  author: GrinProfile;
  grins: Grin[];
  unseen: boolean;
};

/* Couleurs disponibles pour les publications */
export const BG_COLORS = [
  "#FF5A1F",
  "#171717",
  "#008751",
  "#F2E8DE",
  "#2B59C3",
  "#C2185B",
  "#7B3FE4",
  "#F5B700",
];

export const TEXT_COLORS = [
  "#FFFFFF",
  "#171717",
  "#FF5A1F",
  "#008751",
  "#F5B700",
  "#2B59C3",
];

/* Aucun emoji ni sticker : interface sobre et professionnelle */

export function useGrinMedia(path: string | null) {
  return usePrivateMedia("grins", path).url;
}

/* Chargement des publications avec prise en charge hors ligne */
export async function loadGrinGroups(me: string): Promise<GrinGroup[]> {
  const snapshot = await readOfflineSnapshot<GrinGroup[]>(me, "grins")
    .catch(() => null);

  const cached = activeGrinGroups(snapshot ?? []);

  if (!navigator.onLine) return cached;

  const [
    { data: grins, error },
    { data: views },
  ] = await Promise.all([
    supabase
      .from("daily_grins")
      .select(
        "id, author_id, kind, media_path, body, bg, text_color, created_at, expires_at, profiles!daily_grins_author_id_fkey(id, username, display_name, avatar_url)"
      )
      .gt("expires_at", new Date().toISOString())
      .order("created_at", { ascending: true }),

    supabase
      .from("grin_views")
      .select("grin_id")
      .eq("viewer_id", me),
  ]);

  if (error) return cached;

  const seen = new Set((views ?? []).map((view) => view.grin_id));
  const groups = new Map<string, GrinGroup>();

  for (const item of grins ?? []) {
    const { profiles, ...grin } = item as typeof item & {
      profiles: GrinProfile | null;
    };

    if (!profiles) continue;

    let group = groups.get(item.author_id);

    if (!group) {
      group = {
        author: profiles,
        grins: [],
        unseen: false,
      };

      groups.set(item.author_id, group);
    }

    group.grins.push(grin as Grin);

    if (item.author_id !== me && !seen.has(item.id)) {
      group.unseen = true;
    }
  }

  const list = [...groups.values()];

  const mine = list.filter((group) => group.author.id === me);

  const others = list
    .filter((group) => group.author.id !== me)
    .sort((a, b) => {
      const unseenOrder = Number(b.unseen) - Number(a.unseen);

      if (unseenOrder !== 0) return unseenOrder;

      const latestA = a.grins[a.grins.length - 1]?.created_at ?? "";
      const latestB = b.grins[b.grins.length - 1]?.created_at ?? "";

      return latestB.localeCompare(latestA);
    });

  const result = [...mine, ...others];

  await writeOfflineSnapshot(me, "grins", result).catch(() => {});

  return result;
}

/* Chargement des contacts depuis les conversations */
export async function loadContacts(me: string): Promise<GrinProfile[]> {
  const { data: memberships, error: membershipError } = await supabase
    .from("conversation_members")
    .select("conversation_id")
    .eq("user_id", me);

  if (membershipError || !memberships?.length) return [];

  const conversationIds = memberships.map(
    (membership) => membership.conversation_id
  );

  const { data, error } = await supabase
    .from("conversation_members")
    .select(
      "profiles(id, username, display_name, avatar_url)"
    )
    .in("conversation_id", conversationIds)
    .neq("user_id", me);

  if (error || !data) return [];

  const contacts = new Map<string, GrinProfile>();

  for (const row of data) {
    const profile = row.profiles as GrinProfile | null;

    if (profile?.id) {
      contacts.set(profile.id, profile);
    }
  }

  return [...contacts.values()].sort((a, b) =>
    a.display_name.localeCompare(b.display_name)
  );
}

/* Formatage de la date */
export function timeAgo(iso: string) {
  const date = new Date(iso).getTime();

  if (!Number.isFinite(date)) return "";

  const minutes = Math.max(
    1,
    Math.round((Date.now() - date) / 60000)
  );

  if (minutes < 60) {
    return `il y a ${minutes} min`;
  }

  const hours = Math.floor(minutes / 60);

  if (hours < 24) {
    return `il y a ${hours} h`;
  }

  const days = Math.floor(hours / 24);

  return `il y a ${days} j`;
}

/* Préférences des notifications */
const NOTIF_KEY = "grin-notifs";

export const grinNotifsOn = () =>
  typeof localStorage !== "undefined" &&
  localStorage.getItem(NOTIF_KEY) === "1";

export const setGrinNotifs = (on: boolean) => {
  if (typeof localStorage === "undefined") return;

  localStorage.setItem(NOTIF_KEY, on ? "1" : "0");
};

export const EMOJIS = ["😂", "❤️", "🔥", "😍", "👏", "😮", "😢", "🙏"];
export const STICKERS = ["✨", "🎉", "🌍", "☀️", "🌴", "💯", "🥳", "😎", "🐘", "🇨🇮", "☕", "🎶"];
