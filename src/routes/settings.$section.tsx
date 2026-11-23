import { createFileRoute, notFound } from "@tanstack/react-router";
import { RequireAuth } from "@/lib/auth";
import { SECTIONS } from "@/components/settings/catalog";
import { SettingsShell } from "@/components/settings/ui";
import { ProfileSettings, AccountSettings, LogoutSettings } from "@/components/settings/Account";
import {
  PrivacySettings,
  AppearanceSettings,
  NotificationsSettings,
  CallsSettings,
  AccessibilitySettings,
  AdvancedSettings,
} from "@/components/settings/PreferencesPages";
import { StorageSettings } from "@/components/settings/Storage";
import { HelpSettings } from "@/components/settings/Help";
export const Route = createFileRoute("/settings/$section")({
  ssr: false,
  staticData: { sitemap: false },
  loader: ({ params }) => {
    const item = SECTIONS.find((s) => s.id === params.section);
    if (!item) throw notFound();
    return { title: item.label };
  },
  head: ({ loaderData }) => {
    const title = `${loaderData?.title ?? "Paramètres"} — O'Grin`,
      desc = `Gérez ${loaderData?.title?.toLowerCase() ?? "vos paramètres"} sur O'Grin.`;
    return {
      meta: [
        { name: "robots", content: "noindex, nofollow" },
        { title },
        { name: "description", content: desc },
        { property: "og:title", content: title },
        { property: "og:description", content: desc },
        { property: "og:type", content: "website" },
        { name: "twitter:card", content: "summary" },
      ],
    };
  },
  component: () => <RequireAuth>{(s) => <Page me={s.user.id} />}</RequireAuth>,
});
function Page({ me }: { me: string }) {
  const { section } = Route.useParams();
  const { title } = Route.useLoaderData();
  return (
    <SettingsShell title={title}>
      {section === "profile" ? (
        <ProfileSettings me={me} />
      ) : section === "account" ? (
        <AccountSettings />
      ) : section === "privacy" ? (
        <PrivacySettings me={me} />
      ) : section === "notifications" ? (
        <NotificationsSettings />
      ) : section === "appearance" ? (
        <AppearanceSettings />
      ) : section === "storage" ? (
        <StorageSettings me={me} />
      ) : section === "calls" ? (
        <CallsSettings />
      ) : section === "accessibility" ? (
        <AccessibilitySettings />
      ) : section === "advanced" ? (
        <AdvancedSettings />
      ) : section === "help" ? (
        <HelpSettings me={me} />
      ) : (
        <LogoutSettings />
      )}
    </SettingsShell>
  );
}
