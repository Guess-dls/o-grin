import { usePrivateMedia } from "@/lib/offline-media";

function useAvatar(path: string | null | undefined) {
  const external = path && /^https?:/.test(path) ? path : null;
  const { url } = usePrivateMedia("avatars", external ? null : path);
  return external ?? url;
}

export function UserAvatar({ name, url, size = 44 }: { name: string; url?: string | null | undefined; size?: number }) {
  const src = useAvatar(url);
  const initials = name.trim().slice(0, 2).toUpperCase() || "?";
  return src ? (
    <img src={src} alt={name} width={size} height={size} className="shrink-0 rounded-full object-cover" style={{ width: size, height: size }} />
  ) : (
    <div aria-label={name} className="flex shrink-0 items-center justify-center rounded-full bg-secondary font-semibold text-secondary-foreground" style={{ width: size, height: size, fontSize: size * 0.36 }}>
      {initials}
    </div>
  );
}
