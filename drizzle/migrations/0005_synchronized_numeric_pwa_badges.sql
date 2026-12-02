CREATE TABLE public.notification_badge_state (
 user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
 revision bigint NOT NULL DEFAULT 1,
 counts jsonb NOT NULL DEFAULT '{}',
 total bigint NOT NULL DEFAULT 0,
 next_expiry timestamptz
);
GRANT SELECT ON public.notification_badge_state TO authenticated;
GRANT ALL ON public.notification_badge_state TO service_role;
ALTER TABLE public.notification_badge_state ENABLE ROW LEVEL SECURITY;
CREATE POLICY own_badge_state ON public.notification_badge_state FOR SELECT TO authenticated USING (user_id=auth.uid() AND public.settings_assurance_ok());
ALTER TABLE public.push_subscriptions ADD COLUMN badge_revision bigint NOT NULL DEFAULT 0, ADD COLUMN badge_attempt_revision bigint NOT NULL DEFAULT 0, ADD COLUMN badge_attempts integer NOT NULL DEFAULT 0, ADD COLUMN badge_available_at timestamptz NOT NULL DEFAULT now();
CREATE FUNCTION public.unread_counts_for_badge(_user uuid)
RETURNS TABLE(conversation_id uuid, unread_count bigint)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path='' AS $$
 SELECT cm.conversation_id, count(m.id)
 FROM public.conversation_members cm
 LEFT JOIN public.notification_reads nr ON nr.user_id=cm.user_id AND nr.conversation_id=cm.conversation_id
 LEFT JOIN public.messages m ON m.conversation_id=cm.conversation_id AND m.sender_id<>cm.user_id AND m.kind<>'system' AND m.deleted_at IS NULL
 AND (m.expires_at IS NULL OR m.expires_at>now())
 AND m.created_at>greatest(cm.last_read_at,coalesce(nr.read_at,cm.last_read_at))
 AND NOT EXISTS(SELECT 1 FROM public.message_hidden h WHERE h.message_id=m.id AND h.user_id=cm.user_id)
 WHERE cm.user_id=_user GROUP BY cm.conversation_id;
$$;
REVOKE ALL ON FUNCTION public.unread_counts_for_badge(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.unread_counts_for_badge(uuid) TO service_role;
CREATE OR REPLACE FUNCTION public.notification_unread_counts()
RETURNS TABLE(conversation_id uuid, unread_count bigint)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path='' AS $$
 SELECT * FROM public.unread_counts_for_badge(auth.uid()) WHERE public.settings_assurance_ok();
$$;
CREATE FUNCTION public.refresh_notification_badge(_user uuid) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE c jsonb; t bigint; expiry timestamptz; changed boolean;
BEGIN
 INSERT INTO public.notification_badge_state(user_id) SELECT _user WHERE EXISTS(SELECT 1 FROM public.profiles WHERE id=_user) ON CONFLICT DO NOTHING;
 PERFORM 1 FROM public.notification_badge_state WHERE user_id=_user FOR UPDATE;
 SELECT coalesce(jsonb_object_agg(conversation_id::text,unread_count),'{}'),coalesce(sum(unread_count),0) INTO c,t FROM public.unread_counts_for_badge(_user);
 SELECT min(m.expires_at) INTO expiry FROM public.messages m JOIN public.conversation_members cm ON cm.conversation_id=m.conversation_id AND cm.user_id=_user WHERE m.expires_at>now() AND m.deleted_at IS NULL;
 UPDATE public.notification_badge_state SET counts=c,total=t,revision=revision+1,next_expiry=expiry WHERE user_id=_user AND counts IS DISTINCT FROM c;
 changed:=FOUND;
 UPDATE public.notification_badge_state SET next_expiry=expiry WHERE user_id=_user;
 IF changed THEN PERFORM realtime.send('{}'::jsonb,'changed','unread:'||_user::text,true); END IF;
END;
$$;
REVOKE ALL ON FUNCTION public.refresh_notification_badge(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.refresh_notification_badge(uuid) TO service_role;
INSERT INTO public.notification_badge_state(user_id) SELECT id FROM public.profiles;
DO $$ DECLARE u uuid; BEGIN FOR u IN SELECT user_id FROM public.notification_badge_state LOOP PERFORM public.refresh_notification_badge(u); END LOOP; END $$;
CREATE FUNCTION public.notification_badge_snapshot() RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE result jsonb;
BEGIN
 IF auth.uid() IS NULL OR NOT public.settings_assurance_ok() THEN RAISE EXCEPTION 'Forbidden'; END IF;
 PERFORM public.refresh_notification_badge(auth.uid());
 SELECT jsonb_build_object('userId',user_id,'revision',revision::text,'counts',counts,'total',total) INTO result FROM public.notification_badge_state WHERE user_id=auth.uid();
 RETURN result;
END;
$$;
REVOKE ALL ON FUNCTION public.notification_badge_snapshot() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.notification_badge_snapshot() TO authenticated;
CREATE POLICY own_unread_doorbell ON realtime.messages FOR SELECT TO authenticated USING (realtime.topic()='unread:'||auth.uid()::text AND public.settings_assurance_ok());
CREATE FUNCTION public.notification_badge_doorbell() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE rows jsonb; oldrows jsonb; u uuid;
BEGIN
 IF TG_OP<>'DELETE' THEN SELECT coalesce(jsonb_agg(to_jsonb(n)),'[]') INTO rows FROM new_rows n; ELSE rows:='[]'; END IF;
 IF TG_OP<>'INSERT' THEN SELECT coalesce(jsonb_agg(to_jsonb(o)),'[]') INTO oldrows FROM old_rows o; ELSE oldrows:='[]'; END IF;
 FOR u IN
 WITH changed AS (SELECT value AS r FROM jsonb_array_elements(rows||oldrows))
 SELECT DISTINCT id FROM (
 SELECT (r->>'user_id')::uuid AS id FROM changed WHERE r->>'user_id' IS NOT NULL
 UNION SELECT cm.user_id FROM changed c JOIN public.conversation_members cm ON cm.conversation_id=(c.r->>'conversation_id')::uuid
 UNION SELECT cm.user_id FROM changed c JOIN public.messages m ON m.id=(c.r->>'message_id')::uuid JOIN public.conversation_members cm ON cm.conversation_id=m.conversation_id
 ) affected WHERE id IS NOT NULL
 LOOP PERFORM public.refresh_notification_badge(u); END LOOP;
 RETURN NULL;
END;
$$;
REVOKE ALL ON FUNCTION public.notification_badge_doorbell() FROM PUBLIC, anon, authenticated;
DO $$ DECLARE tbl text; BEGIN FOREACH tbl IN ARRAY ARRAY['messages','conversation_members','notification_reads','message_hidden'] LOOP
 EXECUTE format('CREATE TRIGGER badge_insert AFTER INSERT ON public.%I REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION public.notification_badge_doorbell()',tbl);
 EXECUTE format('CREATE TRIGGER badge_update AFTER UPDATE ON public.%I REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION public.notification_badge_doorbell()',tbl);
 EXECUTE format('CREATE TRIGGER badge_delete AFTER DELETE ON public.%I REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION public.notification_badge_doorbell()',tbl);
END LOOP; END $$;
CREATE FUNCTION public.mark_notifications_unread(_conversation uuid) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE at_time timestamptz;
BEGIN
 IF auth.uid() IS NULL OR NOT public.settings_assurance_ok() OR NOT public.is_member(_conversation,auth.uid()) THEN RAISE EXCEPTION 'Forbidden'; END IF;
 SELECT max(created_at)-interval '1 microsecond' INTO at_time FROM public.messages WHERE conversation_id=_conversation AND sender_id<>auth.uid() AND kind<>'system' AND deleted_at IS NULL AND (expires_at IS NULL OR expires_at>now()) AND NOT EXISTS(SELECT 1 FROM public.message_hidden h WHERE h.message_id=messages.id AND h.user_id=auth.uid());
 IF at_time IS NULL THEN RETURN; END IF;
 UPDATE public.conversation_members SET last_read_at=at_time WHERE conversation_id=_conversation AND user_id=auth.uid();
 INSERT INTO public.notification_reads(user_id,conversation_id,read_at) VALUES(auth.uid(),_conversation,at_time) ON CONFLICT(user_id,conversation_id) DO UPDATE SET read_at=excluded.read_at;
END;
$$;
REVOKE ALL ON FUNCTION public.mark_notifications_unread(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.mark_notifications_unread(uuid) TO authenticated;
-- Retire per-message delivery in favor of coalesced snapshots in the same managed callback.
CREATE OR REPLACE FUNCTION public.enqueue_message_push() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$ BEGIN RETURN NEW; END; $$;
COMMENT ON TABLE public.push_deliveries IS 'DEPRECATED: superseded by revision delivery fields on push_subscriptions and notification_badge_state';
CREATE FUNCTION public.claim_badge_push() RETURNS TABLE(subscription_id uuid, user_id uuid, endpoint text, p256dh text, auth text, revision text, total bigint, conversation_id uuid, sound boolean, vibration boolean)
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE u uuid;
BEGIN
 FOR u IN SELECT b.user_id FROM public.notification_badge_state b WHERE b.next_expiry<=now() LOOP PERFORM public.refresh_notification_badge(u); END LOOP;
 RETURN QUERY WITH claimed AS (
 UPDATE public.push_subscriptions s SET badge_attempt_revision=b.revision,badge_attempts=CASE WHEN s.badge_attempt_revision=b.revision THEN s.badge_attempts+1 ELSE 1 END,badge_available_at=now()+interval '2 minutes'
 FROM public.notification_badge_state b WHERE s.user_id=b.user_id AND s.id IN (
 SELECT q.id FROM public.push_subscriptions q JOIN public.notification_badge_state st ON st.user_id=q.user_id JOIN public.user_preferences p ON p.user_id=q.user_id
 WHERE q.badge_revision<st.revision AND (q.badge_attempt_revision<>st.revision OR (q.badge_attempts<5 AND q.badge_available_at<=now())) AND coalesce((p.preferences->>'notifications')::boolean,false)
 ORDER BY q.badge_available_at LIMIT 50 FOR UPDATE OF q SKIP LOCKED)
 RETURNING s.*)
 SELECT s.id,s.user_id,s.endpoint,s.p256dh,s.auth,b.revision::text,b.total,
 (SELECT cm.conversation_id FROM public.conversation_members cm WHERE cm.user_id=s.user_id AND coalesce((b.counts->>cm.conversation_id::text)::bigint,0)>0 ORDER BY cm.conversation_id LIMIT 1),
 NOT coalesce((p.preferences->>'dnd')::boolean,false) AND coalesce((p.preferences->>'sound')::boolean,false),
 NOT coalesce((p.preferences->>'dnd')::boolean,false) AND coalesce((p.preferences->>'vibration')::boolean,false)
 FROM claimed s JOIN public.notification_badge_state b ON b.user_id=s.user_id JOIN public.user_preferences p ON p.user_id=s.user_id;
END;
$$;
REVOKE ALL ON FUNCTION public.claim_badge_push() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_badge_push() TO service_role;