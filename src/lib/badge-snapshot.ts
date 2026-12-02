export type BadgeSnapshot = { userId: string; revision: string; total: number; counts: Record<string, number> };

export function parseBadgeSnapshot(value: unknown): BadgeSnapshot | null {
  if (!value || typeof value !== "object") return null;
  const raw = value as Record<string, unknown>;
  if (typeof raw['userId'] !== "string" || typeof raw['revision'] !== "string" || !/^\d{1,19}$/.test(raw['revision'])
    || typeof raw['total'] !== "number" || !Number.isSafeInteger(raw['total']) || raw['total'] < 0
    || !raw['counts'] || typeof raw['counts'] !== "object" || Array.isArray(raw['counts'])) return null;
  const counts: Record<string, number> = {};
  for (const [key, count] of Object.entries(raw['counts'])) {
    if (typeof count !== "number" || !Number.isSafeInteger(count) || count < 0) return null;
    counts[key] = count;
  }
  if (Object.values(counts).reduce((sum, n) => sum + n, 0) !== raw['total']) return null;
  return { userId: raw['userId'], revision: raw['revision'], total: raw['total'], counts };
}