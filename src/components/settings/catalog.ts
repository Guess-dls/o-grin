import {
  Accessibility,
  Bell,
  CircleHelp,
  HardDrive,
  KeyRound,
  LogOut,
  Palette,
  Phone,
  Shield,
  Sparkles,
  UserRound,
} from "lucide-react";
export const SECTIONS = [
  {
    id: "profile",
    label: "Mon profil",
    hint: "Photo, nom, identifiant, biographie",
    icon: UserRound,
  },
  { id: "account", label: "Compte", hint: "E-mail, mot de passe, suppression", icon: KeyRound },
  {
    id: "privacy",
    label: "Confidentialité et sécurité",
    hint: "Visibilité, blocages, éphémères, lecture",
    icon: Shield,
  },
  {
    id: "notifications",
    label: "Notifications",
    hint: "Sons, vibrations, ne pas déranger",
    icon: Bell,
  },
  {
    id: "appearance",
    label: "Apparence",
    hint: "Thème clair sombre, couleurs, bulles, fonds",
    icon: Palette,
  },
  {
    id: "storage",
    label: "Discussions et stockage",
    hint: "Archives, sauvegarde, téléchargements, qualité",
    icon: HardDrive,
  },
  { id: "calls", label: "Appels", hint: "Audio, vidéo, micro, caméra", icon: Phone },
  {
    id: "accessibility",
    label: "Accessibilité",
    hint: "Texte, contraste, animations",
    icon: Accessibility,
  },
  {
    id: "advanced",
    label: "Fonctionnalités avancées",
    hint: "Traduction, réactions, sessions",
    icon: Sparkles,
  },
  {
    id: "help",
    label: "Aide et assistance",
    hint: "FAQ, support, conditions, confidentialité",
    icon: CircleHelp,
  },
  { id: "logout", label: "Déconnexion", hint: "Cet appareil ou tous les appareils", icon: LogOut },
] as const;
export type SectionId = (typeof SECTIONS)[number]["id"];
export function searchSections(q: string) {
  const n = (s: string) =>
    s
      .normalize("NFD")
      .replace(/\p{Diacritic}/gu, "")
      .toLowerCase();
  const t = n(q.trim());
  return t ? SECTIONS.filter((s) => n(`${s.label} ${s.hint}`).includes(t)) : [...SECTIONS];
}
