-- OneSignal outbox infrastructure for O'Grin.
--
-- Apply this file through Lovable Cloud / Supabase SQL Editor only.
-- It is additive and safe to rerun when the existing schema matches the
-- migrations in this repository. It does not contain or generate a secret.
-- If the legacy onesignal_message_outbox objects exist, the preflight stops
-- instead of creating duplicate functions or triggers; migrate them explicitly.
--
-- Before enabling the worker, insert the SHA-256 fingerprint of
-- OGRIN_OUTBOX_WORKER_SECRET:
--
-- INSERT INTO public.app_worker_secrets (name, secret_sha256)
-- VALUES ('onesignal-outbox', '<64 lowercase hex characters>')
-- ON CONFLICT (name) DO UPDATE
-- SET secret_sha256 = EXCLUDED.secret_sha256, is_active = true;

BEGIN;

DO $preflight$
DECLARE
  missing_columns text;
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'service_role') THEN
    RAISE EXCEPTION 'Required Supabase role service_role does not exist';
  END IF;

  SELECT string_agg(
    format('%I.%I (expected %s)', required.table_name, required.column_name, required.data_type),
    ', '
  )
  INTO missing_columns
  FROM (
    VALUES
      ('profiles', 'id', 'uuid'),
      ('conversations', 'id', 'uuid'),
      ('conversations', 'is_group', 'boolean'),
      ('conversation_members', 'conversation_id', 'uuid'),
      ('conversation_members', 'user_id', 'uuid'),
      ('conversation_members', 'last_read_at', 'timestamp with time zone'),
      ('messages', 'id', 'uuid'),
      ('messages', 'conversation_id', 'uuid'),
      ('messages', 'sender_id', 'uuid'),
      ('messages', 'body', 'text'),
      ('messages', 'kind', 'text'),
      ('messages', 'created_at', 'timestamp with time zone'),
      ('messages', 'deleted_at', 'timestamp with time zone'),
      ('messages', 'expires_at', 'timestamp with time zone'),
      ('messages', 'view_once', 'boolean'),
      ('user_preferences', 'user_id', 'uuid'),
      ('user_preferences', 'preferences', 'jsonb'),
      ('conversation_preferences', 'user_id', 'uuid'),
      ('conversation_preferences', 'conversation_id', 'uuid'),
      ('conversation_preferences', 'muted', 'boolean'),
      ('notification_reads', 'user_id', 'uuid'),
      ('notification_reads', 'conversation_id', 'uuid'),
      ('notification_reads', 'read_at', 'timestamp with time zone'),
      ('message_hidden', 'message_id', 'uuid'),
      ('message_hidden', 'user_id', 'uuid'),
      ('user_blocks', 'blocker_id', 'uuid'),
      ('user_blocks', 'blocked_id', 'uuid'),
      ('push_subscriptions', 'id', 'uuid'),
      ('push_subscriptions', 'user_id', 'uuid'),
      ('push_subscriptions', 'endpoint', 'text'),
      ('push_subscriptions', 'p256dh', 'text'),
      ('push_subscriptions', 'auth', 'text')
  ) AS required(table_name, column_name, data_type)
  LEFT JOIN information_schema.columns actual
    ON actual.table_schema = 'public'
   AND actual.table_name = required.table_name
   AND actual.column_name = required.column_name
   AND actual.data_type = required.data_type
  WHERE actual.column_name IS NULL;

  IF missing_columns IS NOT NULL THEN
    RAISE EXCEPTION 'OneSignal schema prerequisites missing or incompatible: %',
      missing_columns;
  END IF;

  IF to_regclass('public.onesignal_message_outbox') IS NOT NULL
     OR to_regprocedure('public.enqueue_onesignal_message()') IS NOT NULL
     OR to_regprocedure('public.claim_onesignal_message_outbox()') IS NOT NULL
     OR to_regprocedure(
       'public.finish_onesignal_message_outbox(uuid,uuid,text,integer,integer)'
     ) IS NOT NULL
     OR to_regprocedure('public.prune_onesignal_message_outbox()') IS NOT NULL
     OR EXISTS (
       SELECT 1
       FROM pg_trigger trigger_entry
       WHERE trigger_entry.tgname = 'onesignal_enqueue_message'
         AND NOT trigger_entry.tgisinternal
     )
  THEN
    RAISE EXCEPTION
      'Legacy OneSignal outbox objects exist; migrate or remove them explicitly before applying this file';
  END IF;
END;
$preflight$;

CREATE TABLE IF NOT EXISTS public.app_worker_secrets (
  name text PRIMARY KEY,
  secret_sha256 text NOT NULL
    CHECK (secret_sha256 ~ '^[0-9a-f]{64}$'),
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

COMMENT ON TABLE public.app_worker_secrets IS
  'Worker authentication fingerprints. Stores SHA-256 digests only, never plaintext secrets.';

ALTER TABLE public.app_worker_secrets ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.app_worker_secrets FROM PUBLIC, anon, authenticated;
GRANT ALL ON TABLE public.app_worker_secrets TO service_role;

DROP POLICY IF EXISTS app_worker_secrets_service_role ON public.app_worker_secrets;
CREATE POLICY app_worker_secrets_service_role
  ON public.app_worker_secrets
  FOR ALL
  TO service_role
  USING (true)
  WITH CHECK (true);

ALTER TABLE public.push_subscriptions
  ADD COLUMN IF NOT EXISTS provider text,
  ADD COLUMN IF NOT EXISTS onesignal_id text,
  ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT clock_timestamp();

UPDATE public.push_subscriptions
SET provider = 'webpush'
WHERE provider IS NULL;

ALTER TABLE public.push_subscriptions
  ALTER COLUMN provider SET DEFAULT 'webpush',
  ALTER COLUMN provider SET NOT NULL,
  ALTER COLUMN endpoint DROP NOT NULL,
  ALTER COLUMN p256dh DROP NOT NULL,
  ALTER COLUMN auth DROP NOT NULL;

DO $provider_constraint$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'push_subscriptions_provider_check'
      AND conrelid = 'public.push_subscriptions'::regclass
  ) THEN
    ALTER TABLE public.push_subscriptions
      ADD CONSTRAINT push_subscriptions_provider_check
      CHECK (provider IN ('webpush', 'onesignal'));
  END IF;

  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'push_subscriptions_provider_data_check'
      AND conrelid = 'public.push_subscriptions'::regclass
  ) THEN
    ALTER TABLE public.push_subscriptions
      ADD CONSTRAINT push_subscriptions_provider_data_check
      CHECK (
        (
          provider = 'webpush'
          AND endpoint IS NOT NULL
          AND p256dh IS NOT NULL
          AND auth IS NOT NULL
          AND onesignal_id IS NULL
        )
        OR
        (
          provider = 'onesignal'
          AND endpoint IS NULL
          AND p256dh IS NULL
          AND auth IS NULL
          AND onesignal_id IS NOT NULL
          AND length(btrim(onesignal_id)) > 0
        )
      );
  END IF;
END;
$provider_constraint$;

CREATE UNIQUE INDEX IF NOT EXISTS push_subscriptions_webpush_endpoint_uidx
  ON public.push_subscriptions (endpoint)
  WHERE provider = 'webpush';

CREATE UNIQUE INDEX IF NOT EXISTS push_subscriptions_onesignal_id_uidx
  ON public.push_subscriptions (onesignal_id)
  WHERE provider = 'onesignal';

CREATE INDEX IF NOT EXISTS push_subscriptions_onesignal_user_idx
  ON public.push_subscriptions (user_id)
  WHERE provider = 'onesignal';

CREATE TABLE IF NOT EXISTS public.onesignal_outbox_notifications (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  recipient_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  conversation_id uuid NOT NULL REFERENCES public.conversations(id) ON DELETE CASCADE,
  state text NOT NULL DEFAULT 'pending'
    CHECK (state IN ('pending', 'leased', 'sent', 'skipped', 'failed')),
  attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 8),
  available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  lease_token uuid,
  lease_expires_at timestamptz,
  last_http_status integer CHECK (last_http_status BETWEEN 100 AND 599),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (message_id, recipient_id),
  CHECK (
    (
      state = 'leased'
      AND lease_token IS NOT NULL
      AND lease_expires_at IS NOT NULL
    )
    OR
    (
      state <> 'leased'
      AND lease_token IS NULL
      AND lease_expires_at IS NULL
    )
  )
);

COMMENT ON TABLE public.onesignal_outbox_notifications IS
  'Atomic OneSignal delivery queue. Stores references and delivery state only, never message text.';

-- Existing rows from the initial implementation may contain one row per device.
-- Keep one logical delivery per recipient, preferring an active lease or a
-- terminal state, then remove the obsolete per-device reference. Individual
-- push_subscriptions rows remain untouched.
ALTER TABLE public.onesignal_outbox_notifications
  DROP CONSTRAINT IF EXISTS onesignal_outbox_notifications_message_id_subscription_id_key;

WITH ranked AS (
  SELECT
    id,
    row_number() OVER (
      PARTITION BY message_id, recipient_id
      ORDER BY
        CASE state
          WHEN 'leased' THEN 0
          WHEN 'pending' THEN 1
          WHEN 'sent' THEN 2
          WHEN 'skipped' THEN 3
          ELSE 4
        END,
        attempts DESC,
        created_at ASC,
        id ASC
    ) AS rank
  FROM public.onesignal_outbox_notifications
)
DELETE FROM public.onesignal_outbox_notifications outbox
USING ranked
WHERE outbox.id = ranked.id
  AND ranked.rank > 1;

ALTER TABLE public.onesignal_outbox_notifications
  DROP COLUMN IF EXISTS subscription_id;

CREATE UNIQUE INDEX IF NOT EXISTS onesignal_outbox_notifications_message_recipient_uidx
  ON public.onesignal_outbox_notifications (message_id, recipient_id);

CREATE INDEX IF NOT EXISTS onesignal_outbox_notifications_claim_idx
  ON public.onesignal_outbox_notifications (available_at, created_at)
  WHERE state IN ('pending', 'leased');

ALTER TABLE public.onesignal_outbox_notifications ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.onesignal_outbox_notifications
  FROM PUBLIC, anon, authenticated;
GRANT ALL ON TABLE public.onesignal_outbox_notifications TO service_role;

DROP POLICY IF EXISTS onesignal_outbox_notifications_service_role
  ON public.onesignal_outbox_notifications;
CREATE POLICY onesignal_outbox_notifications_service_role
  ON public.onesignal_outbox_notifications
  FOR ALL
  TO service_role
  USING (true)
  WITH CHECK (true);

CREATE OR REPLACE FUNCTION public.register_onesignal_subscription(
  _onesignal_id text
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  normalized_id text;
  subscription_id uuid;
BEGIN
  IF auth.uid() IS NULL OR NOT public.settings_assurance_ok() THEN
    RAISE EXCEPTION 'Forbidden';
  END IF;

  normalized_id := btrim(_onesignal_id);
  IF normalized_id = ''
     OR length(normalized_id) > 128
     OR normalized_id !~ '^[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$'
  THEN
    RAISE EXCEPTION 'Invalid OneSignal subscription ID';
  END IF;

  INSERT INTO public.push_subscriptions (
    user_id,
    provider,
    onesignal_id,
    endpoint,
    p256dh,
    auth
  )
  VALUES (
    auth.uid(),
    'onesignal',
    normalized_id,
    NULL,
    NULL,
    NULL
  )
  ON CONFLICT (onesignal_id) WHERE provider = 'onesignal'
  DO UPDATE SET
    user_id = EXCLUDED.user_id,
    updated_at = clock_timestamp()
  RETURNING id INTO subscription_id;

  RETURN subscription_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.register_onesignal_subscription(text)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.register_onesignal_subscription(text)
  TO authenticated;

CREATE OR REPLACE FUNCTION public.unregister_onesignal_subscription(
  _onesignal_id text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  removed boolean;
BEGIN
  IF auth.uid() IS NULL OR NOT public.settings_assurance_ok() THEN
    RAISE EXCEPTION 'Forbidden';
  END IF;

  DELETE FROM public.push_subscriptions
  WHERE provider = 'onesignal'
    AND user_id = auth.uid()
    AND onesignal_id = btrim(_onesignal_id)
  RETURNING true INTO removed;

  RETURN coalesce(removed, false);
END;
$function$;

REVOKE ALL ON FUNCTION public.unregister_onesignal_subscription(text)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.unregister_onesignal_subscription(text)
  TO authenticated;

CREATE OR REPLACE FUNCTION public.enqueue_onesignal_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF NEW.kind <> 'system'
     AND NEW.deleted_at IS NULL
     AND (NEW.expires_at IS NULL OR NEW.expires_at > clock_timestamp()) THEN
    INSERT INTO public.onesignal_outbox_notifications (
      message_id,
      recipient_id,
      conversation_id
    )
    SELECT
      NEW.id,
      recipient.user_id,
      NEW.conversation_id
    FROM public.conversation_members recipient
    WHERE EXISTS (
      SELECT 1
      FROM public.push_subscriptions subscription
      WHERE subscription.provider = 'onesignal'
        AND subscription.user_id = recipient.user_id
        AND subscription.onesignal_id IS NOT NULL
    )
    AND recipient.conversation_id = NEW.conversation_id
    AND recipient.user_id <> NEW.sender_id
    AND EXISTS (
      SELECT 1
      FROM public.conversation_members sender_membership
      WHERE sender_membership.conversation_id = NEW.conversation_id
        AND sender_membership.user_id = NEW.sender_id
    )
    AND EXISTS (
      SELECT 1
      FROM public.user_preferences preferences
      WHERE preferences.user_id = recipient.user_id
        AND coalesce(
          preferences.preferences->'notifications' = 'true'::jsonb,
          false
        )
        AND NOT coalesce(
          preferences.preferences->'dnd' = 'true'::jsonb,
          false
        )
    )
    AND NOT EXISTS (
      SELECT 1
      FROM public.conversation_preferences conversation_preferences
      WHERE conversation_preferences.user_id = recipient.user_id
        AND conversation_preferences.conversation_id = NEW.conversation_id
        AND conversation_preferences.muted
    )
    AND NOT EXISTS (
      SELECT 1
      FROM public.notification_reads notification_read
      WHERE notification_read.user_id = recipient.user_id
        AND notification_read.conversation_id = NEW.conversation_id
        AND NEW.created_at <= greatest(
          coalesce(recipient.last_read_at, '-infinity'::timestamptz),
          coalesce(notification_read.read_at, '-infinity'::timestamptz)
        )
    )
    AND (
      NEW.created_at > coalesce(recipient.last_read_at, '-infinity'::timestamptz)
      OR NOT EXISTS (
        SELECT 1
        FROM public.notification_reads notification_read
        WHERE notification_read.user_id = recipient.user_id
          AND notification_read.conversation_id = NEW.conversation_id
      )
    )
    AND NOT EXISTS (
      SELECT 1
      FROM public.conversation_members other_member
      JOIN public.user_blocks block_entry
        ON (
          block_entry.blocker_id = other_member.user_id
          AND block_entry.blocked_id = recipient.user_id
        )
        OR (
          block_entry.blocker_id = recipient.user_id
          AND block_entry.blocked_id = other_member.user_id
        )
      WHERE other_member.conversation_id = NEW.conversation_id
        AND other_member.user_id <> recipient.user_id
    )
    AND NOT EXISTS (
      SELECT 1
      FROM public.message_hidden hidden_message
      WHERE hidden_message.message_id = NEW.id
        AND hidden_message.user_id = recipient.user_id
    )
    ON CONFLICT (message_id, recipient_id) DO NOTHING;
  END IF;

  RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_onesignal_notification()
  FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS onesignal_enqueue_notification
  ON public.messages;
CREATE TRIGGER onesignal_enqueue_notification
AFTER INSERT ON public.messages
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_onesignal_notification();

CREATE OR REPLACE FUNCTION public.claim_outbox_notifications(
  _worker_secret_fingerprint text
)
RETURNS TABLE (
  delivery_id uuid,
  lease_token uuid,
  message_id uuid,
  recipient_id uuid,
  conversation_id uuid,
  notification_body text,
  eligible boolean
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF _worker_secret_fingerprint !~ '^[0-9a-f]{64}$'
     OR NOT EXISTS (
       SELECT 1
       FROM public.app_worker_secrets worker_secret
       WHERE worker_secret.name = 'onesignal-outbox'
         AND worker_secret.is_active
         AND worker_secret.secret_sha256 = _worker_secret_fingerprint
     )
  THEN
    RAISE EXCEPTION 'Unauthorized worker';
  END IF;

  RETURN QUERY
  WITH candidates AS (
    SELECT outbox.id
    FROM public.onesignal_outbox_notifications outbox
    WHERE outbox.attempts < 8
      AND (
        (
          outbox.state = 'pending'
          AND outbox.available_at <= clock_timestamp()
        )
        OR
        (
          outbox.state = 'leased'
          AND outbox.lease_expires_at <= clock_timestamp()
        )
      )
    ORDER BY outbox.available_at, outbox.created_at, outbox.id
    LIMIT 50
    FOR UPDATE SKIP LOCKED
  ),
  claimed AS (
    UPDATE public.onesignal_outbox_notifications outbox
    SET state = 'leased',
        attempts = outbox.attempts + 1,
        lease_token = gen_random_uuid(),
        lease_expires_at = clock_timestamp() + interval '2 minutes',
        updated_at = clock_timestamp()
    FROM candidates
    WHERE outbox.id = candidates.id
    RETURNING outbox.*
  ),
  checked AS (
    SELECT
      claimed.id,
      claimed.lease_token,
      claimed.recipient_id,
      claimed.conversation_id,
      claimed.message_id,
      message.view_once,
      preferences.preferences,
      coalesce(
        EXISTS (
          SELECT 1
          FROM public.push_subscriptions subscription
          WHERE subscription.provider = 'onesignal'
            AND subscription.onesignal_id IS NOT NULL
            AND subscription.user_id = claimed.recipient_id
        )
        AND message.id IS NOT NULL
        AND message.conversation_id = claimed.conversation_id
        AND recipient_membership.user_id IS NOT NULL
        AND message.sender_id <> claimed.recipient_id
        AND EXISTS (
          SELECT 1
          FROM public.conversation_members sender_membership
          WHERE sender_membership.conversation_id = claimed.conversation_id
            AND sender_membership.user_id = message.sender_id
        )
        AND message.kind <> 'system'
        AND message.deleted_at IS NULL
        AND (
          message.expires_at IS NULL
          OR message.expires_at > clock_timestamp()
        )
        AND message.created_at > greatest(
          coalesce(recipient_membership.last_read_at, '-infinity'::timestamptz),
          coalesce(notification_read.read_at, '-infinity'::timestamptz)
        )
        AND coalesce(
          preferences.preferences->'notifications' = 'true'::jsonb,
          false
        )
        AND NOT coalesce(
          preferences.preferences->'dnd' = 'true'::jsonb,
          false
        )
        AND NOT coalesce(conversation_preferences.muted, false)
        AND NOT EXISTS (
          SELECT 1
          FROM public.conversation_members other_member
          JOIN public.user_blocks block_entry
            ON (
              block_entry.blocker_id = other_member.user_id
              AND block_entry.blocked_id = claimed.recipient_id
            )
            OR (
              block_entry.blocker_id = claimed.recipient_id
              AND block_entry.blocked_id = other_member.user_id
            )
          WHERE other_member.conversation_id = claimed.conversation_id
            AND other_member.user_id <> claimed.recipient_id
        )
        AND NOT EXISTS (
          SELECT 1
          FROM public.message_hidden hidden_message
          WHERE hidden_message.message_id = claimed.message_id
            AND hidden_message.user_id = claimed.recipient_id
        ),
        false
      ) AS eligible
    FROM claimed
    LEFT JOIN public.messages message
      ON message.id = claimed.message_id
    LEFT JOIN public.conversation_members recipient_membership
      ON recipient_membership.conversation_id = claimed.conversation_id
     AND recipient_membership.user_id = claimed.recipient_id
    LEFT JOIN public.user_preferences preferences
      ON preferences.user_id = claimed.recipient_id
    LEFT JOIN public.conversation_preferences conversation_preferences
      ON conversation_preferences.user_id = claimed.recipient_id
     AND conversation_preferences.conversation_id = claimed.conversation_id
    LEFT JOIN public.notification_reads notification_read
      ON notification_read.user_id = claimed.recipient_id
     AND notification_read.conversation_id = claimed.conversation_id
  )
  SELECT
    checked.id,
    checked.lease_token,
    checked.message_id,
    checked.recipient_id,
    checked.conversation_id,
    CASE
      WHEN checked.eligible
       AND checked.preferences->'previews' = 'true'::jsonb
       AND NOT coalesce(checked.view_once, false)
        THEN coalesce(nullif((
          SELECT left(message_body.body, 120)
          FROM public.messages message_body
          WHERE message_body.id = checked.message_id
            AND message_body.deleted_at IS NULL
            AND (
              message_body.expires_at IS NULL
              OR message_body.expires_at > clock_timestamp()
            )
        ), ''), 'Nouveau message')
      ELSE 'Nouveau message'
    END,
    checked.eligible
  FROM checked;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_outbox_notifications(text)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_outbox_notifications(text)
  TO service_role;

CREATE OR REPLACE FUNCTION public.complete_outbox_notification(
  _worker_secret_fingerprint text,
  _delivery_id uuid,
  _lease_token uuid,
  _result text,
  _http_status integer,
  _retry_after_seconds integer DEFAULT NULL
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  current_attempts integer;
  retry_delay integer;
  new_state text;
BEGIN
  IF _worker_secret_fingerprint !~ '^[0-9a-f]{64}$'
     OR NOT EXISTS (
       SELECT 1
       FROM public.app_worker_secrets worker_secret
       WHERE worker_secret.name = 'onesignal-outbox'
         AND worker_secret.is_active
         AND worker_secret.secret_sha256 = _worker_secret_fingerprint
     )
  THEN
    RAISE EXCEPTION 'Unauthorized worker';
  END IF;

  IF _result IS NULL
     OR _result NOT IN ('sent', 'retry', 'failed', 'skipped') THEN
    RAISE EXCEPTION 'Invalid OneSignal delivery result';
  END IF;

  IF _http_status IS NOT NULL
     AND (_http_status < 100 OR _http_status > 599) THEN
    RAISE EXCEPTION 'Invalid HTTP status';
  END IF;

  SELECT outbox.attempts
  INTO current_attempts
  FROM public.onesignal_outbox_notifications outbox
  WHERE outbox.id = _delivery_id
    AND outbox.lease_token = _lease_token
    AND outbox.state = 'leased'
    AND outbox.lease_expires_at > clock_timestamp()
  FOR UPDATE;

  IF NOT FOUND THEN
    RETURN false;
  END IF;

  IF _result = 'retry' AND current_attempts < 8 THEN
    IF _retry_after_seconds IS NULL THEN
      retry_delay := least(
        900,
        5 * power(2::numeric, least(current_attempts - 1, 8))::integer
      );
    ELSE
      retry_delay := least(3600, greatest(1, _retry_after_seconds));
    END IF;
    new_state := 'pending';
  ELSIF _result = 'retry' THEN
    new_state := 'failed';
  ELSE
    new_state := _result;
  END IF;

  UPDATE public.onesignal_outbox_notifications outbox
  SET state = new_state,
      available_at = CASE
        WHEN new_state = 'pending'
          THEN clock_timestamp() + make_interval(secs => retry_delay)
        ELSE outbox.available_at
      END,
      last_http_status = _http_status,
      lease_token = NULL,
      lease_expires_at = NULL,
      updated_at = clock_timestamp()
  WHERE outbox.id = _delivery_id
    AND outbox.lease_token = _lease_token
    AND outbox.state = 'leased'
    AND outbox.lease_expires_at > clock_timestamp();

  RETURN true;
END;
$function$;

REVOKE ALL ON FUNCTION public.complete_outbox_notification(text,uuid,uuid,text,integer,integer)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.complete_outbox_notification(text,uuid,uuid,text,integer,integer)
  TO service_role;

CREATE OR REPLACE FUNCTION public.prune_onesignal_outbox_notifications()
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  UPDATE public.onesignal_outbox_notifications outbox
  SET state = 'failed',
      lease_token = NULL,
      lease_expires_at = NULL,
      updated_at = clock_timestamp()
  WHERE outbox.state = 'leased'
    AND outbox.lease_expires_at <= clock_timestamp()
    AND outbox.attempts >= 8;

  DELETE FROM public.onesignal_outbox_notifications outbox
  WHERE outbox.state IN ('sent', 'skipped', 'failed')
    AND outbox.updated_at < clock_timestamp() - interval '35 days';
END;
$function$;

REVOKE ALL ON FUNCTION public.prune_onesignal_outbox_notifications()
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.prune_onesignal_outbox_notifications()
  TO service_role;

CREATE OR REPLACE FUNCTION public.enqueue_message_push()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $function$
BEGIN
  IF NEW.kind <> 'system' AND NEW.deleted_at IS NULL THEN
    INSERT INTO public.push_deliveries(message_id, subscription_id)
    SELECT NEW.id, subscription.id
    FROM public.push_subscriptions subscription
    JOIN public.conversation_members cm
      ON cm.user_id = subscription.user_id
     AND cm.conversation_id = NEW.conversation_id
    JOIN public.user_preferences preferences
      ON preferences.user_id = subscription.user_id
    LEFT JOIN public.conversation_preferences conversation_preferences
      ON conversation_preferences.user_id = subscription.user_id
     AND conversation_preferences.conversation_id = NEW.conversation_id
    WHERE subscription.provider = 'webpush'
      AND subscription.user_id <> NEW.sender_id
      AND coalesce((preferences.preferences->>'notifications')::boolean, false)
      AND NOT coalesce((preferences.preferences->>'dnd')::boolean, false)
      AND NOT coalesce(conversation_preferences.muted, false)
      AND NOT public.is_blocked_in(NEW.conversation_id, subscription.user_id)
    ON CONFLICT(message_id, subscription_id) DO NOTHING;
  END IF;
  RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.claim_badge_push()
RETURNS TABLE(
  subscription_id uuid,
  user_id uuid,
  endpoint text,
  p256dh text,
  auth text,
  revision text,
  total bigint,
  conversation_id uuid,
  sound boolean,
  vibration boolean
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  user_id uuid;
BEGIN
  FOR user_id IN
    SELECT badge.user_id
    FROM public.notification_badge_state badge
    WHERE badge.next_expiry <= now()
  LOOP
    PERFORM public.refresh_notification_badge(user_id);
  END LOOP;

  RETURN QUERY
  WITH claimed AS (
    UPDATE public.push_subscriptions subscription
    SET badge_attempt_revision = badge.revision,
        badge_attempts = CASE
          WHEN subscription.badge_attempt_revision = badge.revision
            THEN subscription.badge_attempts + 1
          ELSE 1
        END,
        badge_available_at = now() + interval '2 minutes'
    FROM public.notification_badge_state badge
    WHERE subscription.user_id = badge.user_id
      AND subscription.provider = 'webpush'
      AND subscription.endpoint IS NOT NULL
      AND subscription.id IN (
        SELECT candidate.id
        FROM public.push_subscriptions candidate
        JOIN public.notification_badge_state state
          ON state.user_id = candidate.user_id
        JOIN public.user_preferences preferences
          ON preferences.user_id = candidate.user_id
        WHERE candidate.provider = 'webpush'
          AND candidate.endpoint IS NOT NULL
          AND candidate.badge_revision < state.revision
          AND (
            candidate.badge_attempt_revision <> state.revision
            OR (
              candidate.badge_attempts < 5
              AND candidate.badge_available_at <= now()
            )
          )
          AND coalesce(
            (preferences.preferences->>'notifications')::boolean,
            false
          )
          AND NOT coalesce(
            (preferences.preferences->>'dnd')::boolean,
            false
          )
        ORDER BY candidate.badge_available_at
        LIMIT 50
        FOR UPDATE OF candidate SKIP LOCKED
      )
    RETURNING subscription.*
  )
  SELECT
    claimed.id,
    claimed.user_id,
    claimed.endpoint,
    claimed.p256dh,
    claimed.auth,
    badge.revision::text,
    badge.total,
    eligible.conversation_id,
    eligible.conversation_id IS NOT NULL
      AND coalesce((preferences.preferences->>'sound')::boolean, false),
    eligible.conversation_id IS NOT NULL
      AND coalesce((preferences.preferences->>'vibration')::boolean, false)
  FROM claimed
  JOIN public.notification_badge_state badge
    ON badge.user_id = claimed.user_id
  JOIN public.user_preferences preferences
    ON preferences.user_id = claimed.user_id
  LEFT JOIN LATERAL (
    SELECT conversation_member.conversation_id
    FROM public.conversation_members conversation_member
    LEFT JOIN public.conversation_preferences conversation_preferences
      ON conversation_preferences.user_id = claimed.user_id
     AND conversation_preferences.conversation_id = conversation_member.conversation_id
    WHERE conversation_member.user_id = claimed.user_id
      AND coalesce(
        (badge.counts->>conversation_member.conversation_id::text)::bigint,
        0
      ) > 0
      AND NOT coalesce(conversation_preferences.muted, false)
      AND NOT public.is_blocked_in(
        conversation_member.conversation_id,
        claimed.user_id
      )
    ORDER BY conversation_member.conversation_id
    LIMIT 1
  ) eligible ON true;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_badge_push()
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_badge_push()
  TO service_role;

COMMIT;
