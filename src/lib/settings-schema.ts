import { z } from "zod";

export const preferencesSchema = z.object({
  theme: z.enum(["system", "light", "dark"]).default("system"),
  accent: z.enum(["orange", "rose", "green"]).default("orange"),
  bubble: z.enum(["soft", "compact"]).default("soft"),
  wallpaper: z.enum(["plain", "peach", "dots"]).default("plain"),
  textSize: z.enum(["small", "normal", "large"]).default("normal"),
  fontSize: z.number().int().min(14).max(22).default(16),
  highContrast: z.boolean().default(false),
  reducedMotion: z.boolean().default(false),
  notifications: z.boolean().default(false),
  sound: z.boolean().default(false),
  ringtone: z.enum(["soft", "bright", "bell"]).default("soft"),
  vibration: z.boolean().default(false),
  previews: z.boolean().default(false),
  dnd: z.boolean().default(false),
  autoImages: z.boolean().default(true),
  autoVideos: z.boolean().default(false),
  autoDocuments: z.boolean().default(false),
  imageQuality: z.enum(["standard", "original"]).default("original"),
  avatarVisibility: z.enum(["everyone", "contacts", "nobody"]).default("everyone"),
  infoVisibility: z.enum(["everyone", "contacts", "nobody"]).default("contacts"),
  readReceipts: z.boolean().default(true),
  disappear: z
    .union([z.literal(0), z.literal(86400), z.literal(604800), z.literal(7776000)])
    .default(0),
  translation: z.boolean().default(false),
  language: z
    .enum(["fr", "en", "es", "pt", "de", "it", "ar", "zh", "ru", "tr", "sw"])
    .default("fr"),
  outgoingLanguage: z
    .enum(["fr", "en", "es", "pt", "de", "it", "ar", "zh", "ru", "tr", "sw"])
    .default("en"),
});
export type Preferences = z.infer<typeof preferencesSchema>;
export const defaultPreferences = preferencesSchema.parse({});
export const accountDetailsSchema = z.object({
  first_name: z.string().trim().max(50),
  last_name: z.string().trim().max(50),
  phone: z
    .string()
    .trim()
    .refine((v) => !v || /^\+?[0-9 ()-]{6,25}$/.test(v), "Numéro de téléphone invalide"),
  bio: z.string().trim().max(200),
});
export const profileSchema = z.object({
  display_name: z.string().trim().min(1, "Nom requis").max(50),
  username: z
    .string()
    .trim()
    .toLowerCase()
    .regex(/^[a-z0-9_]{3,20}$/, "Identifiant : 3 à 20 lettres, chiffres ou _"),
});
export const deletionSchema = z.object({
  confirmation: z.literal("SUPPRIMER"),
  acknowledged: z.literal(true),
});
export const archiveSchema = z.object({
  format: z.literal("ogrin-personal-archive"),
  version: z.literal(1),
  messages: z
    .array(
      z.object({
        id: z.string().uuid(),
        conversation_id: z.string().uuid(),
        body: z.string().max(4000),
        created_at: z.string().datetime({ offset: true }),
        sender_id: z.string().uuid(),
      }),
    )
    .max(50000),
});
export const SETTINGS_VERSION = "1.1.0";
