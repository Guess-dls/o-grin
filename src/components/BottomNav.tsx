import { Link } from "@tanstack/react-router";
import { MessageCircle, Megaphone, UserRound } from "lucide-react";

const ITEMS = [
  { to: "/chats", label: "Discussions", icon: MessageCircle },
  { to: "/grins", label: "Grin du jour", icon: Megaphone },
  { to: "/settings", label: "Réglages", icon: UserRound },
] as const;

export function BottomNav() {
  return (
    <nav aria-label="Navigation principale" className="fixed inset-x-0 bottom-0 z-20 border-t border-border bg-background/95 pb-[env(safe-area-inset-bottom)] backdrop-blur">
      <div className="mx-auto grid max-w-2xl grid-cols-3">
        {ITEMS.map(({ to, label, icon: Icon }) => (
          <Link key={to} to={to} aria-label={label} title={label}
            className="group flex h-16 items-center justify-center text-muted-foreground transition-colors"
            activeProps={{ className: "text-primary" }}>
            <span className="flex h-11 w-11 items-center justify-center rounded-full transition-colors group-data-[status=active]:bg-primary/10">
              <Icon className="h-5 w-5" />
            </span>
          </Link>
        ))}
      </div>
    </nav>
  );
}
