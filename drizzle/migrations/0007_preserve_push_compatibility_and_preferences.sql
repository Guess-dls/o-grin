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
COMMENT ON TABLE public.push_deliveries IS 'DEPRECATED: legacy compatibility queue; current callback delivers coalesced notification_badge_state revisions';
CREATE OR REPLACE FUNCTION public.claim_badge_push() RETURNS TABLE(subscription_id uuid, user_id uuid, endpoint text, p256dh text, auth text, revision text, total bigint, conversation_id uuid, sound boolean, vibration boolean)
LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE u uuid;
BEGIN
 FOR u IN SELECT b.user_id FROM public.notification_badge_state b WHERE b.next_expiry<=now() LOOP PERFORM public.refresh_notification_badge(u); END LOOP;
 RETURN QUERY WITH claimed AS (
 UPDATE public.push_subscriptions s SET badge_attempt_revision=b.revision,badge_attempts=CASE WHEN s.badge_attempt_revision=b.revision THEN s.badge_attempts+1 ELSE 1 END,badge_available_at=now()+interval '2 minutes'
 FROM public.notification_badge_state b WHERE s.user_id=b.user_id AND s.id IN (
 SELECT q.id FROM public.push_subscriptions q JOIN public.notification_badge_state st ON st.user_id=q.user_id JOIN public.user_preferences p ON p.user_id=q.user_id
 WHERE q.badge_revision<st.revision AND (q.badge_attempt_revision<>st.revision OR (q.badge_attempts<5 AND q.badge_available_at<=now()))
 AND coalesce((p.preferences->>'notifications')::boolean,false) AND NOT coalesce((p.preferences->>'dnd')::boolean,false)
 ORDER BY q.badge_available_at LIMIT 50 FOR UPDATE OF q SKIP LOCKED)
 RETURNING s.*)
 SELECT s.id,s.user_id,s.endpoint,s.p256dh,s.auth,b.revision::text,b.total, eligible.conversation_id,
 eligible.conversation_id IS NOT NULL AND coalesce((p.preferences->>'sound')::boolean,false),
 eligible.conversation_id IS NOT NULL AND coalesce((p.preferences->>'vibration')::boolean,false)
 FROM claimed s JOIN public.notification_badge_state b ON b.user_id=s.user_id JOIN public.user_preferences p ON p.user_id=s.user_id
 LEFT JOIN LATERAL (
 SELECT cm.conversation_id FROM public.conversation_members cm
 LEFT JOIN public.conversation_preferences cp ON cp.user_id=s.user_id AND cp.conversation_id=cm.conversation_id
 WHERE cm.user_id=s.user_id AND coalesce((b.counts->>cm.conversation_id::text)::bigint,0)>0
 AND NOT coalesce(cp.muted,false) AND NOT public.is_blocked_in(cm.conversation_id,s.user_id)
 ORDER BY cm.conversation_id LIMIT 1
 ) eligible ON true;
END;
$$;