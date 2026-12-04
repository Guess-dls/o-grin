import type { CapacitorConfig } from "@capacitor/cli";

const config: CapacitorConfig = {
  appId: "com.ogrin.app",
  appName: "O'Grin",
  webDir: "dist/client",
  server: {
    // Initial Android wrapper: serve the deployed app so web releases appear without reinstalling.
    // This is a connected prototype configuration, not an offline bundled production build.
    url: "https://ogrin.mity.rest",
    cleartext: false,
    allowNavigation: ["ogrin.mity.rest"],
  },
  plugins: {
    PushNotifications: {
      presentationOptions: ["badge", "sound", "alert"],
    },
  },
};

export default config;
