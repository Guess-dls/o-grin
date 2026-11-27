CREATE TABLE public.push_subscriptions (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
 endpoint text NOT NULL UNIQUE,
 p256dh text NOT NULL,
 auth text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.push_subscriptions TO authenticated;
GRANT ALL ON public.push_subscriptions TO service_role;
ALTER TABLE public.push_subscriptions ENABLE ROW LEVEL SECURITY;
CREATE POLICY own_push_subscriptions ON public.push_subscriptions TO authenticated USING (user_id = auth.uid() AND public.settings_assurance_ok()) WITH CHECK (user_id = auth.uid() AND public.settings_assurance_ok());
CREATE TABLE public.notification_reads (
 user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
 conversation_id uuid NOT NULL REFERENCES public.conversations(id) ON DELETE CASCADE,
 read_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY (user_id, conversation_id)
);
GRANT SELECT ON public.notification_reads TO authenticated;
GRANT ALL ON public.notification_reads TO service_role;
ALTER TABLE public.notification_reads ENABLE ROW LEVEL SECURITY;
CREATE POLICY own_notification_reads ON public.notification_reads FOR SELECT TO authenticated USING (user_id = auth.uid() AND public.settings_assurance_ok());
CREATE TABLE public.push_deliveries (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
 subscription_id uuid NOT NULL REFERENCES public.push_subscriptions(id) ON DELETE CASCADE,
 attempts integer NOT NULL DEFAULT 0,
 available_at timestamptz NOT NULL DEFAULT now(),
 delivered_at timestamptz,
 UNIQUE (message_id, subscription_id)
);
GRANT ALL ON public.push_deliveries TO service_role;
ALTER TABLE public.push_deliveries ENABLE ROW LEVEL SECURITY;
CREATE INDEX push_deliveries_pending ON public.push_deliveries(available_at) WHERE delivered_at IS NULL;
CREATE INDEX messages_unread_count ON public.messages(conversation_id, created_at) WHERE deleted_at IS NULL;
CREATE OR REPLACE FUNCTION public.notification_unread_counts()
RETURNS TABLE(conversation_id uuid, unread_count bigint)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
 SELECT cm.conversation_id, count(m.id)
 FROM public.conversation_members cm
 LEFT JOIN public.notification_reads nr ON nr.user_id = cm.user_id AND nr.conversation_id = cm.conversation_id
 LEFT JOIN public.messages m ON m.conversation_id = cm.conversation_id
 AND m.sender_id <> cm.user_id AND m.kind <> 'system' AND m.deleted_at IS NULL
 AND (m.expires_at IS NULL OR m.expires_at > now())
 AND m.created_at > greatest(cm.last_read_at, coalesce(nr.read_at, cm.last_read_at))
 AND NOT EXISTS (SELECT 1 FROM public.message_hidden h WHERE h.message_id = m.id AND h.user_id = cm.user_id)
 WHERE cm.user_id = auth.uid() AND public.settings_assurance_ok()
 GROUP BY cm.conversation_id;
$$;
REVOKE ALL ON FUNCTION public.notification_unread_counts() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.notification_unread_counts() TO authenticated;
CREATE OR REPLACE FUNCTION public.mark_notifications_read(_conversation uuid)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 IF auth.uid() IS NULL OR NOT public.settings_assurance_ok() OR NOT public.is_member(_conversation, auth.uid()) THEN RAISE EXCEPTION 'Forbidden'; END IF;
 INSERT INTO public.notification_reads(user_id, conversation_id, read_at) VALUES(auth.uid(), _conversation, now())
 ON CONFLICT(user_id, conversation_id) DO UPDATE SET read_at = excluded.read_at;
END;
$$;
REVOKE ALL ON FUNCTION public.mark_notifications_read(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.mark_notifications_read(uuid) TO authenticated;
CREATE OR REPLACE FUNCTION public.enqueue_message_push()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 IF NEW.kind <> 'system' AND NEW.deleted_at IS NULL THEN
 INSERT INTO public.push_deliveries(message_id, subscription_id)
 SELECT NEW.id, s.id FROM public.push_subscriptions s
 JOIN public.conversation_members cm ON cm.user_id = s.user_id AND cm.conversation_id = NEW.conversation_id
 JOIN public.user_preferences p ON p.user_id = s.user_id
 LEFT JOIN public.conversation_preferences cp ON cp.user_id = s.user_id AND cp.conversation_id = NEW.conversation_id
 WHERE s.user_id <> NEW.sender_id AND coalesce((p.preferences->>'notifications')::boolean, false)
 AND NOT coalesce((p.preferences->>'dnd')::boolean, false) AND NOT coalesce(cp.muted, false)
 AND NOT public.is_blocked_in(NEW.conversation_id, s.user_id)
 ON CONFLICT(message_id, subscription_id) DO NOTHING;
 END IF;
 RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION public.enqueue_message_push() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER message_push_queue AFTER INSERT ON public.messages FOR EACH ROW EXECUTE FUNCTION public.enqueue_message_push();
CREATE OR REPLACE FUNCTION public.claim_push_deliveries()
RETURNS TABLE(delivery_id uuid, subscription_id uuid, endpoint text, p256dh text, auth text, conversation_id uuid, body text, previews boolean, sound boolean, vibration boolean)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 RETURN QUERY
 WITH claimed AS (
 UPDATE public.push_deliveries d SET attempts = d.attempts + 1, available_at = now() + interval '2 minutes'
 WHERE d.id IN (SELECT q.id FROM public.push_deliveries q WHERE q.delivered_at IS NULL AND q.attempts < 5 AND q.available_at <= now() ORDER BY q.available_at LIMIT 50 FOR UPDATE SKIP LOCKED)
 RETURNING d.*
 )
 SELECT d.id, s.id, s.endpoint, s.p256dh, s.auth, m.conversation_id,
 CASE WHEN m.view_once THEN '' ELSE left(m.body, 120) END,
 coalesce((p.preferences->>'previews')::boolean, false), coalesce((p.preferences->>'sound')::boolean, false), coalesce((p.preferences->>'vibration')::boolean, false)
 FROM claimed d JOIN public.push_subscriptions s ON s.id = d.subscription_id
 JOIN public.messages m ON m.id = d.message_id
 JOIN public.conversation_members cm ON cm.conversation_id = m.conversation_id AND cm.user_id = s.user_id
 JOIN public.user_preferences p ON p.user_id = s.user_id
 LEFT JOIN public.notification_reads nr ON nr.user_id = s.user_id AND nr.conversation_id = m.conversation_id
 LEFT JOIN public.conversation_preferences cp ON cp.user_id = s.user_id AND cp.conversation_id = m.conversation_id
 WHERE coalesce((p.preferences->>'notifications')::boolean, false) AND NOT coalesce((p.preferences->>'dnd')::boolean, false) AND NOT coalesce(cp.muted, false)
 AND m.deleted_at IS NULL AND (m.expires_at IS NULL OR m.expires_at > now())
 AND m.created_at > greatest(cm.last_read_at, coalesce(nr.read_at, cm.last_read_at))
 AND NOT public.is_blocked_in(m.conversation_id, s.user_id)
 AND NOT EXISTS(SELECT 1 FROM public.message_hidden h WHERE h.message_id = m.id AND h.user_id = s.user_id);
END;
$$;
REVOKE ALL ON FUNCTION public.claim_push_deliveries() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_push_deliveries() TO service_role;