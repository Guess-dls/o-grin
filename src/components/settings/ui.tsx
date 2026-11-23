import { Link } from "@tanstack/react-router";
import { ArrowLeft, ChevronRight, Clock, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Switch } from "@/components/ui/switch";
import { Button } from "@/components/ui/button";
import { BottomNav } from "@/components/BottomNav";
export function SettingsShell({
  title,
  children,
  back = true,
}: {
  title: string;
  children: ReactNode;
  back?: boolean;
}) {
  return (
    <main className="mx-auto min-h-dvh max-w-2xl px-4 pb-32 pt-4 sm:px-6">
      <header className="sticky top-0 z-10 -mx-4 mb-4 flex items-center gap-2 bg-background/90 px-4 py-2 backdrop-blur">
        {back && (
          <Link
            to="/settings"
            aria-label="Retour"
            className="grid h-11 w-11 place-items-center rounded-full hover:bg-secondary"
          >
            <ArrowLeft className="h-5 w-5" />
          </Link>
        )}
        <h1 className="text-2xl font-bold">{title}</h1>
      </header>
      <div className="space-y-5 animate-in fade-in duration-300">{children}</div>
      <BottomNav />
    </main>
  );
}
export function Section({ title, children }: { title?: string; children: ReactNode }) {
  return (
    <section>
      {title && (
        <h2 className="mb-2 px-1 text-xs font-bold uppercase tracking-wide text-muted-foreground">
          {title}
        </h2>
      )}
      <div className="overflow-hidden rounded-3xl bg-card shadow-soft divide-y divide-border">
        {children}
      </div>
    </section>
  );
}
export function Item({
  icon: Icon,
  label,
  hint,
  children,
}: {
  icon: LucideIcon;
  label: string;
  hint?: string | undefined;
  children?: ReactNode;
}) {
  return (
    <div className="flex min-h-16 items-center gap-3 px-4 py-3">
      <span className="grid h-9 w-9 shrink-0 place-items-center rounded-xl bg-primary/10 text-primary">
        <Icon className="h-[18px] w-[18px]" />
      </span>
      <span className="min-w-0 flex-1">
        <span className="block font-semibold">{label}</span>
        {hint && <span className="block text-xs text-muted-foreground">{hint}</span>}
      </span>
      {children}
    </div>
  );
}
export function Toggle({
  icon,
  label,
  hint,
  checked,
  onChange,
  disabled,
}: {
  icon: LucideIcon;
  label: string;
  hint?: string;
  checked: boolean;
  onChange: (v: boolean) => void;
  disabled?: boolean;
}) {
  return (
    <Item icon={icon} label={label} hint={hint}>
      <Switch checked={checked} disabled={disabled} onCheckedChange={onChange} aria-label={label} />
    </Item>
  );
}
export function Choice<T extends string | number>({
  icon,
  label,
  value,
  options,
  onChange,
}: {
  icon: LucideIcon;
  label: string;
  value: T;
  options: { v: T; l: string }[];
  onChange: (v: T) => void;
}) {
  return (
    <div className="px-4 py-3">
      <Item icon={icon} label={label} />
      <div className="flex flex-wrap gap-2 pl-12">
        {options.map((o) => (
          <Button
            key={String(o.v)}
            type="button"
            variant={value === o.v ? "default" : "secondary"}
            size="sm"
            aria-pressed={value === o.v}
            onClick={() => onChange(o.v)}
            className="rounded-full"
          >
            {o.l}
          </Button>
        ))}
      </div>
    </div>
  );
}
export function Unavailable({
  icon,
  label,
  reason,
}: {
  icon: LucideIcon;
  label: string;
  reason: string;
}) {
  return (
    <Item icon={icon} label={label} hint={reason}>
      <Clock aria-label="Indisponible" className="h-4 w-4 shrink-0 text-muted-foreground" />
    </Item>
  );
}
export function Nav({
  icon: Icon,
  label,
  hint,
  to,
  danger,
}: {
  icon: LucideIcon;
  label: string;
  hint?: string;
  to: string;
  danger?: boolean;
}) {
  return (
    <Link
      to="/settings/$section"
      params={{ section: to }}
      className={`flex min-h-16 items-center gap-3 px-4 py-3 transition-colors hover:bg-secondary ${danger ? "text-destructive" : ""}`}
    >
      <span
        className={`grid h-10 w-10 shrink-0 place-items-center rounded-2xl ${danger ? "bg-destructive/10" : "bg-sunset text-primary-foreground"}`}
      >
        <Icon className="h-5 w-5" />
      </span>
      <span className="min-w-0 flex-1">
        <span className="block font-semibold">{label}</span>
        {hint && <span className="block truncate text-xs text-muted-foreground">{hint}</span>}
      </span>
      <ChevronRight className="h-4 w-4 text-muted-foreground" />
    </Link>
  );
}
