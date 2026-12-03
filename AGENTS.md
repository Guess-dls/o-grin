<!-- LOVABLE:BEGIN -->
> [!IMPORTANT]
> This project is connected to [Lovable](https://lovable.dev). Avoid rewriting
> published git history — force pushing, or rebasing/amending/squashing commits
> that are already pushed — as it rewrites history on Lovable's side and the
> user will likely lose their project history.
>
> Commits you push to the connected branch sync back to Lovable and show up in
> the editor, so keep the branch in a working state.

## What Lovable manages

Rules outside this block are the project's own. Change the pieces below in
Lovable, not by hand. With the [Lovable MCP](https://mcp.lovable.dev)
connected, `send_message` asks Lovable to do it; otherwise ask the user to
use the editor.

- **Database.** Do not add or edit `supabase/migrations/` or `drizzle/`.
  Ask Lovable to change the schema.
- **Generated files.** Do not edit a file whose header says it is automatically
  generated.
- **AI gateway.** Keep model calls on Lovable's gateway, and keep
  `LOVABLE_API_KEY` out of browser code.
- **Connectors.** Lovable provides native connectors. `list_connectors` shows
  which are enabled; `add_connector` only returns the dashboard link. When a
  connector is enabled, calls go through the connector gateway and need
  `LOVABLE_API_KEY`. When Lovable does not provide one, users can bring their
  own key and store it in Secrets.
- **Secrets.** Lovable manages them. Do not put secret values in the repo.
<!-- LOVABLE:END -->


## Settings architecture
- Settings categories render through `/settings/$section` with a shared catalog and controls to keep navigation and styling consistent.
- User preferences use owner-only rows, atomic patch RPCs, account-scoped browser caches, and realtime updates; never substitute browser storage for authorization.
- Private avatar paths are resolved with short-lived signed URLs and storage audience policies, never public buckets.
- Restored archives are private read-only copies and never impersonate senders or recreate original chat messages.
- Unsupported services remain noninteractive with their dependency explained; do not ship placebo switches.
- MFA challenges gate authenticated UI; privileged account deletion is authenticated and double-confirmed.
- Full profile reads are owner/contact-scoped; new-contact discovery uses the bounded, MFA-checked identity-only search RPC to avoid exposing the full profile directory.

## PWA architecture
- Generate the app worker with vite-plugin-pwa; only pwa-registration may register it, refusing dev, preview, iframe, insecure contexts and the sw=off kill switch to prevent stale previews.
- Cache public offline UI, icons, same-origin hashed assets and NetworkFirst public shells only for the client-rendered chats/Grins routes; never persist personalized HTML, APIs or OAuth. Authenticated chat/Grin snapshots and media may live only in account-scoped IndexedDB for offline reading, never Cache Storage, and must be cleared on logout.
- Mark installation only on appinstalled or standalone launch; defer automatic offers for seven days after dismissal and use manual Safari instructions on iOS because browsers control installation.

## Messaging notifications
- Keep the dedicated messaging worker cache-free and scoped separately from the offline app worker so push does not change preview caching behavior.
- Store push subscriptions owner-only, enqueue deliveries in a database trigger, and process them through a managed authenticated callback so every message source (including offline replay) is covered.
- Compute unread counts in an owner-scoped database RPC, excluding outgoing, hidden, deleted, expired and system messages; share the result across navigation and conversation badges.
- Derive VAPID keys from the managed signing seed only inside server handlers; never expose the private key or arbitrary push destinations.
- Badge snapshots use the existing unread rules, owner-only revisioned state and private per-user doorbells; the existing managed push callback coalesces latest snapshots per subscription rather than sending duplicate per-message alerts.
- The messaging worker serializes badge writes with a minimal IndexedDB account/revision binding, cleared on logout; it stores no message content or credentials and rejects old or other-account pushes.
- Keep real-message badge regressions in e2e/badges.py with two temporary authorized sessions; unit tests cannot certify physical OS icon rendering.
