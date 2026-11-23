CREATE TABLE public.profiles (
  id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  username text NOT NULL UNIQUE,
  display_name text NOT NULL DEFAULT '',
  avatar_url text,
  created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE ON public.profiles TO authenticated;
GRANT ALL ON public.profiles TO service_role;
ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
CREATE POLICY "profiles readable by signed-in users" ON public.profiles FOR SELECT TO authenticated USING (true);
CREATE POLICY "users update own profile" ON public.profiles FOR UPDATE TO authenticated USING (id = auth.uid()) WITH CHECK (id = auth.uid());
CREATE POLICY "users insert own profile" ON public.profiles FOR INSERT TO authenticated WITH CHECK (id = auth.uid());

CREATE OR REPLACE FUNCTION public.handle_new_user()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE base text; candidate text; n int := 0;
BEGIN
  base := lower(regexp_replace(coalesce(NEW.raw_user_meta_data->>'username', split_part(NEW.email,'@',1), 'user'), '[^a-zA-Z0-9_]', '', 'g'));
  IF base = '' THEN base := 'user'; END IF;
  candidate := base;
  WHILE EXISTS (SELECT 1 FROM public.profiles WHERE username = candidate) LOOP
    n := n + 1; candidate := base || n::text;
  END LOOP;
  INSERT INTO public.profiles (id, username, display_name)
  VALUES (NEW.id, candidate, coalesce(NEW.raw_user_meta_data->>'display_name', NEW.raw_user_meta_data->>'full_name', candidate));
  RETURN NEW;
END $$;
CREATE TRIGGER on_auth_user_created AFTER INSERT ON auth.users FOR EACH ROW EXECUTE FUNCTION public.handle_new_user();

CREATE TABLE public.conversations (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  is_group boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  last_message_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE public.conversation_members (
  conversation_id uuid NOT NULL REFERENCES public.conversations(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  last_read_at timestamptz NOT NULL DEFAULT 'epoch',
  PRIMARY KEY (conversation_id, user_id)
);
CREATE TABLE public.messages (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  conversation_id uuid NOT NULL REFERENCES public.conversations(id) ON DELETE CASCADE,
  sender_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 4000),
  client_id uuid NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX messages_conv_created ON public.messages(conversation_id, created_at DESC);

GRANT SELECT ON public.conversations TO authenticated;
GRANT SELECT, UPDATE ON public.conversation_members TO authenticated;
GRANT SELECT, INSERT ON public.messages TO authenticated;
GRANT ALL ON public.conversations, public.conversation_members, public.messages TO service_role;
ALTER TABLE public.conversations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.conversation_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;

CREATE OR REPLACE FUNCTION public.is_member(_conv uuid, _user uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (SELECT 1 FROM public.conversation_members WHERE conversation_id = _conv AND user_id = _user)
$$;

CREATE POLICY "members read conversations" ON public.conversations FOR SELECT TO authenticated USING (public.is_member(id, auth.uid()));
CREATE POLICY "members read membership" ON public.conversation_members FOR SELECT TO authenticated USING (public.is_member(conversation_id, auth.uid()));
CREATE POLICY "users update own read marker" ON public.conversation_members FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE POLICY "members read messages" ON public.messages FOR SELECT TO authenticated USING (public.is_member(conversation_id, auth.uid()));
CREATE POLICY "members send messages" ON public.messages FOR INSERT TO authenticated WITH CHECK (sender_id = auth.uid() AND public.is_member(conversation_id, auth.uid()));

CREATE OR REPLACE FUNCTION public.bump_conversation()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  UPDATE public.conversations SET last_message_at = NEW.created_at WHERE id = NEW.conversation_id;
  UPDATE public.conversation_members SET last_read_at = NEW.created_at WHERE conversation_id = NEW.conversation_id AND user_id = NEW.sender_id;
  RETURN NEW;
END $$;
CREATE TRIGGER messages_bump AFTER INSERT ON public.messages FOR EACH ROW EXECUTE FUNCTION public.bump_conversation();

CREATE OR REPLACE FUNCTION public.start_direct_conversation(_other uuid)
RETURNS uuid LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE me uuid := auth.uid(); conv uuid;
BEGIN
  IF me IS NULL THEN RAISE EXCEPTION 'not authenticated'; END IF;
  IF _other = me OR NOT EXISTS (SELECT 1 FROM public.profiles WHERE id = _other) THEN RAISE EXCEPTION 'invalid user'; END IF;
  SELECT c.id INTO conv FROM public.conversations c
    JOIN public.conversation_members a ON a.conversation_id = c.id AND a.user_id = me
    JOIN public.conversation_members b ON b.conversation_id = c.id AND b.user_id = _other
    WHERE c.is_group = false LIMIT 1;
  IF conv IS NOT NULL THEN RETURN conv; END IF;
  INSERT INTO public.conversations DEFAULT VALUES RETURNING id INTO conv;
  INSERT INTO public.conversation_members (conversation_id, user_id) VALUES (conv, me), (conv, _other);
  RETURN conv;
END $$;
REVOKE EXECUTE ON FUNCTION public.start_direct_conversation(uuid) FROM anon, public;
GRANT EXECUTE ON FUNCTION public.start_direct_conversation(uuid) TO authenticated;

ALTER PUBLICATION supabase_realtime ADD TABLE public.messages;
ALTER PUBLICATION supabase_realtime ADD TABLE public.conversation_members;
ALTER TABLE public.conversation_members REPLICA IDENTITY FULL;

ALTER TABLE public.messages DROP CONSTRAINT IF EXISTS messages_body_check;
ALTER TABLE public.messages ALTER COLUMN body SET DEFAULT '';
ALTER TABLE public.messages ADD COLUMN attachment_path text;
ALTER TABLE public.messages ADD COLUMN attachment_kind text;
ALTER TABLE public.messages ADD COLUMN attachment_name text;
ALTER TABLE public.messages ADD COLUMN attachment_size bigint;
ALTER TABLE public.messages ADD COLUMN view_once boolean NOT NULL DEFAULT false;
ALTER TABLE public.messages ADD CONSTRAINT messages_content_check CHECK (
  char_length(body) <= 4000
  AND (char_length(body) > 0 OR attachment_path IS NOT NULL)
  AND (attachment_kind IS NULL OR attachment_kind IN ('image','video','audio','file'))
  AND (NOT view_once OR attachment_kind IN ('image','video'))
);
CREATE UNIQUE INDEX messages_attachment_path_key ON public.messages(attachment_path) WHERE attachment_path IS NOT NULL;

CREATE TABLE public.message_views (
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  viewed_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (message_id, user_id)
);
GRANT SELECT, INSERT ON public.message_views TO authenticated;
GRANT ALL ON public.message_views TO service_role;
ALTER TABLE public.message_views ENABLE ROW LEVEL SECURITY;
CREATE POLICY "members read views" ON public.message_views FOR SELECT TO authenticated
  USING (EXISTS (SELECT 1 FROM public.messages m WHERE m.id = message_id AND public.is_member(m.conversation_id, auth.uid())));
CREATE POLICY "recipient records own view" ON public.message_views FOR INSERT TO authenticated
  WITH CHECK (user_id = auth.uid() AND EXISTS (
    SELECT 1 FROM public.messages m WHERE m.id = message_id AND m.view_once AND m.sender_id <> auth.uid() AND public.is_member(m.conversation_id, auth.uid())));

CREATE OR REPLACE FUNCTION public.can_read_attachment(_path text)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.messages m
    WHERE m.attachment_path = _path
      AND public.is_member(m.conversation_id, auth.uid())
      AND (NOT m.view_once OR m.sender_id = auth.uid()
           OR NOT EXISTS (SELECT 1 FROM public.message_views v WHERE v.message_id = m.id AND v.user_id = auth.uid()
                          AND v.viewed_at < now() - interval '2 minutes'))
  )
$$;

CREATE POLICY "members upload attachments" ON storage.objects FOR INSERT TO authenticated
  WITH CHECK (bucket_id = 'attachments' AND public.is_member(((storage.foldername(name))[1])::uuid, auth.uid())
              AND (storage.foldername(name))[2] = auth.uid()::text);
CREATE POLICY "members read attachments" ON storage.objects FOR SELECT TO authenticated
  USING (bucket_id = 'attachments' AND (
    public.can_read_attachment(name)
    OR ((storage.foldername(name))[2] = auth.uid()::text AND public.is_member(((storage.foldername(name))[1])::uuid, auth.uid()))
  ));

ALTER PUBLICATION supabase_realtime ADD TABLE public.message_views;

ALTER TABLE public.conversations ADD COLUMN messages_locked boolean NOT NULL DEFAULT false;
ALTER TABLE public.conversation_members ADD COLUMN is_admin boolean NOT NULL DEFAULT true;
ALTER TABLE public.messages ADD COLUMN kind text NOT NULL DEFAULT 'user';
ALTER TABLE public.messages ADD COLUMN deleted_at timestamptz;

CREATE TABLE public.message_hidden (
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  hidden_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (message_id, user_id)
);
GRANT SELECT ON public.message_hidden TO authenticated;
GRANT ALL ON public.message_hidden TO service_role;
ALTER TABLE public.message_hidden ENABLE ROW LEVEL SECURITY;
CREATE POLICY "users read own hidden" ON public.message_hidden FOR SELECT TO authenticated USING (user_id = auth.uid());

DROP POLICY IF EXISTS "members send messages" ON public.messages;
CREATE POLICY "members send messages" ON public.messages FOR INSERT TO authenticated
  WITH CHECK (sender_id = auth.uid() AND kind = 'user' AND deleted_at IS NULL AND public.is_member(conversation_id, auth.uid()));

CREATE OR REPLACE FUNCTION public.set_messages_locked(_conv uuid, _locked boolean)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE me uuid := auth.uid(); cur boolean;
BEGIN
  IF me IS NULL THEN RAISE EXCEPTION 'not authenticated'; END IF;
  IF NOT EXISTS (SELECT 1 FROM conversation_members WHERE conversation_id = _conv AND user_id = me AND is_admin) THEN
    RAISE EXCEPTION 'forbidden' USING ERRCODE = '42501';
  END IF;
  SELECT messages_locked INTO cur FROM conversations WHERE id = _conv FOR UPDATE;
  IF cur = _locked THEN RETURN; END IF;
  UPDATE conversations SET messages_locked = _locked WHERE id = _conv;
  INSERT INTO messages (conversation_id, sender_id, body, client_id, kind)
  VALUES (_conv, me, CASE WHEN _locked
    THEN '🔒 Le verrouillage des messages a été activé. Les messages ne peuvent plus être supprimés pour tout le monde.'
    ELSE '🔓 Le verrouillage des messages a été désactivé. Les messages peuvent de nouveau être supprimés pour tout le monde.' END,
    gen_random_uuid(), 'system');
END $$;
REVOKE EXECUTE ON FUNCTION public.set_messages_locked(uuid, boolean) FROM anon, public;
GRANT EXECUTE ON FUNCTION public.set_messages_locked(uuid, boolean) TO authenticated;

CREATE OR REPLACE FUNCTION public.delete_message_for_everyone(_msg uuid)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE me uuid := auth.uid(); m record; locked boolean;
BEGIN
  IF me IS NULL THEN RAISE EXCEPTION 'not authenticated'; END IF;
  SELECT * INTO m FROM messages WHERE id = _msg;
  IF m IS NULL OR m.sender_id <> me OR m.kind <> 'user' THEN RAISE EXCEPTION 'forbidden' USING ERRCODE = '42501'; END IF;
  SELECT messages_locked INTO locked FROM conversations WHERE id = m.conversation_id FOR SHARE;
  IF locked THEN RAISE EXCEPTION 'messages locked' USING ERRCODE = 'P0001', HINT = 'locked'; END IF;
  IF m.deleted_at IS NOT NULL THEN RETURN; END IF;
  UPDATE messages SET deleted_at = now(), body = '', attachment_path = NULL, attachment_kind = NULL,
    attachment_name = NULL, attachment_size = NULL WHERE id = _msg;
  IF m.attachment_path IS NOT NULL THEN
    DELETE FROM storage.objects WHERE bucket_id = 'attachments' AND name = m.attachment_path;
  END IF;
END $$;
REVOKE EXECUTE ON FUNCTION public.delete_message_for_everyone(uuid) FROM anon, public;
GRANT EXECUTE ON FUNCTION public.delete_message_for_everyone(uuid) TO authenticated;

CREATE OR REPLACE FUNCTION public.hide_message_for_me(_msg uuid)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE me uuid := auth.uid(); conv uuid;
BEGIN
  IF me IS NULL THEN RAISE EXCEPTION 'not authenticated'; END IF;
  SELECT conversation_id INTO conv FROM messages WHERE id = _msg;
  IF conv IS NULL OR NOT is_member(conv, me) THEN RAISE EXCEPTION 'forbidden' USING ERRCODE = '42501'; END IF;
  INSERT INTO message_hidden (message_id, user_id) VALUES (_msg, me) ON CONFLICT DO NOTHING;
END $$;
REVOKE EXECUTE ON FUNCTION public.hide_message_for_me(uuid) FROM anon, public;
GRANT EXECUTE ON FUNCTION public.hide_message_for_me(uuid) TO authenticated;

CREATE OR REPLACE FUNCTION public.guard_locked_delete()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF NEW.deleted_at IS NOT NULL AND OLD.deleted_at IS NULL
     AND (SELECT messages_locked FROM conversations WHERE id = NEW.conversation_id) THEN
    RAISE EXCEPTION 'messages locked';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER messages_guard_locked BEFORE UPDATE ON public.messages FOR EACH ROW EXECUTE FUNCTION public.guard_locked_delete();
CREATE OR REPLACE FUNCTION public.guard_locked_hard_delete()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF (SELECT messages_locked FROM conversations WHERE id = OLD.conversation_id) THEN
    RAISE EXCEPTION 'messages locked';
  END IF;
  RETURN OLD;
END $$;
CREATE TRIGGER messages_guard_locked_del BEFORE DELETE ON public.messages FOR EACH ROW EXECUTE FUNCTION public.guard_locked_hard_delete();

ALTER PUBLICATION supabase_realtime ADD TABLE public.conversations;

CREATE OR REPLACE FUNCTION public.is_contact(_a uuid, _b uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (SELECT 1 FROM conversation_members m1 JOIN conversation_members m2 ON m1.conversation_id = m2.conversation_id
    WHERE m1.user_id = _a AND m2.user_id = _b AND _a <> _b)
$$;

CREATE TABLE public.grin_privacy (
  user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
  mode text NOT NULL DEFAULT 'contacts' CHECK (mode IN ('contacts','except','only')),
  user_ids uuid[] NOT NULL DEFAULT '{}',
  updated_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE ON public.grin_privacy TO authenticated;
GRANT ALL ON public.grin_privacy TO service_role;
ALTER TABLE public.grin_privacy ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own privacy read" ON public.grin_privacy FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "own privacy insert" ON public.grin_privacy FOR INSERT TO authenticated WITH CHECK (user_id = auth.uid());
CREATE POLICY "own privacy update" ON public.grin_privacy FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());

CREATE TABLE public.daily_grins (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  author_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  kind text NOT NULL CHECK (kind IN ('image','video','text')),
  media_path text,
  body text NOT NULL DEFAULT '',
  bg text NOT NULL DEFAULT '#FF5A1F',
  text_color text NOT NULL DEFAULT '#FFFFFF',
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL DEFAULT now() + interval '24 hours',
  CHECK (kind = 'text' OR media_path IS NOT NULL),
  CHECK (char_length(body) <= 700)
);
CREATE INDEX daily_grins_author_idx ON public.daily_grins(author_id, created_at DESC);
CREATE INDEX daily_grins_exp_idx ON public.daily_grins(expires_at);

CREATE OR REPLACE FUNCTION public.can_view_grin(_grin uuid, _viewer uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (
    SELECT 1 FROM daily_grins g LEFT JOIN grin_privacy p ON p.user_id = g.author_id
    WHERE g.id = _grin AND g.expires_at > now() AND (
      g.author_id = _viewer OR (
        is_contact(g.author_id, _viewer) AND (
          coalesce(p.mode,'contacts') = 'contacts'
          OR (p.mode = 'except' AND NOT (_viewer = ANY(p.user_ids)))
          OR (p.mode = 'only' AND _viewer = ANY(p.user_ids))
        )
      )
    )
  )
$$;

CREATE OR REPLACE FUNCTION public.guard_grin_insert() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  NEW.created_at := now();
  NEW.expires_at := now() + interval '24 hours';
  IF NEW.media_path IS NOT NULL AND split_part(NEW.media_path, '/', 1) <> NEW.author_id::text THEN
    RAISE EXCEPTION 'invalid media path';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER daily_grins_guard BEFORE INSERT ON public.daily_grins FOR EACH ROW EXECUTE FUNCTION public.guard_grin_insert();

GRANT SELECT, INSERT, DELETE ON public.daily_grins TO authenticated;
GRANT ALL ON public.daily_grins TO service_role;
ALTER TABLE public.daily_grins ENABLE ROW LEVEL SECURITY;
CREATE POLICY "view allowed grins" ON public.daily_grins FOR SELECT TO authenticated USING (public.can_view_grin(id, auth.uid()));
CREATE POLICY "author publishes" ON public.daily_grins FOR INSERT TO authenticated WITH CHECK (author_id = auth.uid());
CREATE POLICY "author deletes" ON public.daily_grins FOR DELETE TO authenticated USING (author_id = auth.uid());

CREATE TABLE public.grin_views (
  grin_id uuid NOT NULL REFERENCES public.daily_grins(id) ON DELETE CASCADE,
  viewer_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  viewed_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (grin_id, viewer_id)
);
GRANT SELECT, INSERT ON public.grin_views TO authenticated;
GRANT ALL ON public.grin_views TO service_role;
ALTER TABLE public.grin_views ENABLE ROW LEVEL SECURITY;
CREATE POLICY "viewer or author reads views" ON public.grin_views FOR SELECT TO authenticated USING (
  viewer_id = auth.uid() OR EXISTS (SELECT 1 FROM public.daily_grins g WHERE g.id = grin_id AND g.author_id = auth.uid()));
CREATE POLICY "viewer records view" ON public.grin_views FOR INSERT TO authenticated WITH CHECK (
  viewer_id = auth.uid() AND public.can_view_grin(grin_id, auth.uid()));

CREATE TABLE public.grin_reactions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  grin_id uuid NOT NULL REFERENCES public.daily_grins(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  emoji text NOT NULL CHECK (char_length(emoji) <= 16),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX grin_reactions_grin_idx ON public.grin_reactions(grin_id);
GRANT SELECT, INSERT, DELETE ON public.grin_reactions TO authenticated;
GRANT ALL ON public.grin_reactions TO service_role;
ALTER TABLE public.grin_reactions ENABLE ROW LEVEL SECURITY;
CREATE POLICY "reactor or author reads" ON public.grin_reactions FOR SELECT TO authenticated USING (
  user_id = auth.uid() OR EXISTS (SELECT 1 FROM public.daily_grins g WHERE g.id = grin_id AND g.author_id = auth.uid()));
CREATE POLICY "react to visible grin" ON public.grin_reactions FOR INSERT TO authenticated WITH CHECK (
  user_id = auth.uid() AND public.can_view_grin(grin_id, auth.uid()));
CREATE POLICY "remove own reaction" ON public.grin_reactions FOR DELETE TO authenticated USING (user_id = auth.uid());

CREATE POLICY "grins upload own folder" ON storage.objects FOR INSERT TO authenticated WITH CHECK (
  bucket_id = 'grins' AND (storage.foldername(name))[1] = auth.uid()::text);
CREATE POLICY "grins read visible" ON storage.objects FOR SELECT TO authenticated USING (
  bucket_id = 'grins' AND EXISTS (SELECT 1 FROM public.daily_grins g WHERE g.media_path = name AND public.can_view_grin(g.id, auth.uid())));
CREATE POLICY "grins delete own" ON storage.objects FOR DELETE TO authenticated USING (
  bucket_id = 'grins' AND (storage.foldername(name))[1] = auth.uid()::text);

ALTER PUBLICATION supabase_realtime ADD TABLE public.daily_grins;
ALTER PUBLICATION supabase_realtime ADD TABLE public.grin_views;
ALTER PUBLICATION supabase_realtime ADD TABLE public.grin_reactions;

CREATE TABLE public.user_blocks (
  blocker_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  blocked_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (blocker_id, blocked_id),
  CHECK (blocker_id <> blocked_id)
);
GRANT SELECT, INSERT, DELETE ON public.user_blocks TO authenticated;
GRANT ALL ON public.user_blocks TO service_role;
ALTER TABLE public.user_blocks ENABLE ROW LEVEL SECURITY;
CREATE POLICY "see blocks involving me" ON public.user_blocks FOR SELECT TO authenticated USING (blocker_id = auth.uid() OR blocked_id = auth.uid());
CREATE POLICY "block others" ON public.user_blocks FOR INSERT TO authenticated WITH CHECK (blocker_id = auth.uid());
CREATE POLICY "unblock" ON public.user_blocks FOR DELETE TO authenticated USING (blocker_id = auth.uid());

CREATE TABLE public.user_reports (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  reporter_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  reported_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  conversation_id uuid REFERENCES public.conversations(id) ON DELETE SET NULL,
  reason text NOT NULL CHECK (char_length(reason) BETWEEN 1 AND 60),
  details text NOT NULL DEFAULT '' CHECK (char_length(details) <= 1000),
  created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT ON public.user_reports TO authenticated;
GRANT ALL ON public.user_reports TO service_role;
ALTER TABLE public.user_reports ENABLE ROW LEVEL SECURITY;
CREATE POLICY "reporter reads own" ON public.user_reports FOR SELECT TO authenticated USING (reporter_id = auth.uid());
CREATE POLICY "report as self" ON public.user_reports FOR INSERT TO authenticated WITH CHECK (reporter_id = auth.uid() AND reporter_id <> reported_id);

CREATE OR REPLACE FUNCTION public.is_blocked_in(_conv uuid, _user uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (
    SELECT 1 FROM conversation_members o JOIN user_blocks b
      ON (b.blocker_id = o.user_id AND b.blocked_id = _user) OR (b.blocker_id = _user AND b.blocked_id = o.user_id)
    WHERE o.conversation_id = _conv AND o.user_id <> _user
  )
$$;

DROP POLICY "members send messages" ON public.messages;
CREATE POLICY "members send messages" ON public.messages FOR INSERT TO authenticated WITH CHECK (
  sender_id = auth.uid() AND kind = 'user' AND deleted_at IS NULL
  AND public.is_member(conversation_id, auth.uid()) AND NOT public.is_blocked_in(conversation_id, auth.uid()));

ALTER PUBLICATION supabase_realtime ADD TABLE public.user_blocks;

CREATE TABLE public.message_reactions (
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  user_id uuid NOT NULL,
  emoji text NOT NULL CHECK (char_length(emoji) <= 8),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (message_id, user_id)
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.message_reactions TO authenticated;
GRANT ALL ON public.message_reactions TO service_role;
ALTER TABLE public.message_reactions ENABLE ROW LEVEL SECURITY;
CREATE POLICY "members read reactions" ON public.message_reactions FOR SELECT TO authenticated
  USING (EXISTS (SELECT 1 FROM public.messages m WHERE m.id = message_id AND public.is_member(m.conversation_id, auth.uid())));
CREATE POLICY "members add own reaction" ON public.message_reactions FOR INSERT TO authenticated
  WITH CHECK (user_id = auth.uid() AND EXISTS (SELECT 1 FROM public.messages m WHERE m.id = message_id AND public.is_member(m.conversation_id, auth.uid())));
CREATE POLICY "update own reaction" ON public.message_reactions FOR UPDATE TO authenticated
  USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE POLICY "delete own reaction" ON public.message_reactions FOR DELETE TO authenticated
  USING (user_id = auth.uid());
ALTER PUBLICATION supabase_realtime ADD TABLE public.message_reactions;

ALTER TABLE public.conversations ADD COLUMN disappear_seconds integer NOT NULL DEFAULT 0;
ALTER TABLE public.messages ADD COLUMN expires_at timestamptz;

CREATE TABLE public.user_preferences (
 user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
 preferences jsonb NOT NULL DEFAULT '{}'::jsonb,
 updated_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE ON public.user_preferences TO authenticated;
GRANT ALL ON public.user_preferences TO service_role;
ALTER TABLE public.user_preferences ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own preferences read" ON public.user_preferences FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "own preferences create" ON public.user_preferences FOR INSERT TO authenticated WITH CHECK (user_id = auth.uid());
CREATE POLICY "own preferences update" ON public.user_preferences FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE TABLE public.account_details (
 user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
 first_name text NOT NULL DEFAULT '', last_name text NOT NULL DEFAULT '', phone text NOT NULL DEFAULT '', bio text NOT NULL DEFAULT ''
);
GRANT SELECT, INSERT, UPDATE ON public.account_details TO authenticated;
GRANT ALL ON public.account_details TO service_role;
ALTER TABLE public.account_details ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own account details read" ON public.account_details FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "own account details insert" ON public.account_details FOR INSERT TO authenticated WITH CHECK (user_id = auth.uid());
CREATE POLICY "own account details update" ON public.account_details FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE TABLE public.conversation_preferences (
 user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
 conversation_id uuid NOT NULL REFERENCES public.conversations(id) ON DELETE CASCADE,
 archived boolean NOT NULL DEFAULT false, pinned boolean NOT NULL DEFAULT false, muted boolean NOT NULL DEFAULT false,
 PRIMARY KEY(user_id, conversation_id)
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.conversation_preferences TO authenticated;
GRANT ALL ON public.conversation_preferences TO service_role;
ALTER TABLE public.conversation_preferences ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own conversation settings" ON public.conversation_preferences FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid() AND public.is_member(conversation_id, auth.uid()));
CREATE TABLE public.personal_archives (
 user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
 archive jsonb NOT NULL, updated_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.personal_archives TO authenticated;
GRANT ALL ON public.personal_archives TO service_role;
ALTER TABLE public.personal_archives ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own personal archive" ON public.personal_archives FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE TABLE public.support_requests (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
 subject text NOT NULL CHECK (char_length(subject) BETWEEN 3 AND 120), details text NOT NULL CHECK (char_length(details) BETWEEN 10 AND 4000), created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT ON public.support_requests TO authenticated;
GRANT ALL ON public.support_requests TO service_role;
ALTER TABLE public.support_requests ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own support read" ON public.support_requests FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "own support send" ON public.support_requests FOR INSERT TO authenticated WITH CHECK (user_id = auth.uid());
CREATE OR REPLACE FUNCTION public.save_preferences(_patch jsonb) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE result jsonb;
BEGIN
 IF auth.uid() IS NULL OR jsonb_typeof(_patch) <> 'object' OR octet_length(_patch::text) > 16384 THEN RAISE EXCEPTION 'invalid preferences'; END IF;
 INSERT INTO public.user_preferences(user_id, preferences) VALUES(auth.uid(), _patch)
 ON CONFLICT(user_id) DO UPDATE SET preferences = user_preferences.preferences || EXCLUDED.preferences, updated_at = now()
 RETURNING preferences INTO result;
 RETURN result;
END $$;
REVOKE ALL ON FUNCTION public.save_preferences(jsonb) FROM public, anon;
GRANT EXECUTE ON FUNCTION public.save_preferences(jsonb) TO authenticated;
CREATE OR REPLACE FUNCTION public.can_view_profile_field(_owner uuid, _field text) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
 SELECT auth.uid() IS NOT NULL AND (_owner = auth.uid() OR (
 NOT EXISTS(SELECT 1 FROM user_blocks WHERE (blocker_id = _owner AND blocked_id = auth.uid()) OR (blocked_id = _owner AND blocker_id = auth.uid())) AND (
 coalesce((SELECT preferences->>_field FROM user_preferences WHERE user_id = _owner), CASE WHEN _field = 'avatarVisibility' THEN 'everyone' ELSE 'contacts' END) = 'everyone'
 OR (coalesce((SELECT preferences->>_field FROM user_preferences WHERE user_id = _owner),'contacts') = 'contacts' AND is_contact(_owner, auth.uid())))))
$$;
REVOKE ALL ON FUNCTION public.can_view_profile_field(uuid,text) FROM public, anon;
GRANT EXECUTE ON FUNCTION public.can_view_profile_field(uuid,text) TO authenticated;
CREATE OR REPLACE FUNCTION public.profile_avatar(_owner uuid) RETURNS text LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
 SELECT avatar_url FROM profiles WHERE id = _owner AND can_view_profile_field(_owner,'avatarVisibility')
$$;
REVOKE ALL ON FUNCTION public.profile_avatar(uuid) FROM public, anon;
GRANT EXECUTE ON FUNCTION public.profile_avatar(uuid) TO authenticated;
REVOKE SELECT ON public.profiles FROM authenticated;
GRANT SELECT(id, username, display_name, created_at, avatar_url) ON public.profiles TO authenticated;
COMMENT ON COLUMN public.profiles.avatar_url IS 'Storage path in the private avatars bucket; visibility is enforced by storage policies.';
CREATE POLICY "visible personal details" ON public.account_details FOR SELECT TO authenticated USING (public.can_view_profile_field(user_id,'infoVisibility'));
CREATE POLICY "avatar upload" ON storage.objects FOR INSERT TO authenticated WITH CHECK (bucket_id = 'avatars' AND (storage.foldername(name))[1] = auth.uid()::text);
CREATE POLICY "avatar read" ON storage.objects FOR SELECT TO authenticated USING (bucket_id = 'avatars' AND public.can_view_profile_field(((storage.foldername(name))[1])::uuid,'avatarVisibility'));
CREATE POLICY "avatar delete" ON storage.objects FOR DELETE TO authenticated USING (bucket_id = 'avatars' AND (storage.foldername(name))[1] = auth.uid()::text);
CREATE POLICY "own attachment cleanup" ON storage.objects FOR DELETE TO authenticated USING (bucket_id = 'attachments' AND (storage.foldername(name))[2] = auth.uid()::text AND NOT EXISTS (SELECT 1 FROM public.messages m JOIN public.conversations c ON c.id = m.conversation_id WHERE m.attachment_path = name AND c.messages_locked));
CREATE OR REPLACE FUNCTION public.set_disappear(_conv uuid, _secs integer) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 IF NOT public.is_member(_conv, auth.uid()) THEN RAISE EXCEPTION 'not a member' USING ERRCODE = '42501'; END IF;
 IF _secs NOT IN (0,3600,86400,604800,7776000) THEN RAISE EXCEPTION 'invalid duration'; END IF;
 UPDATE public.conversations SET disappear_seconds = _secs WHERE id = _conv;
END $$;
GRANT EXECUTE ON FUNCTION public.set_disappear(uuid, integer) TO authenticated;
CREATE OR REPLACE FUNCTION public.set_message_expiry() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE s integer;
BEGIN
 SELECT disappear_seconds INTO s FROM conversations WHERE id = NEW.conversation_id;
 IF coalesce(s,0) = 0 THEN SELECT coalesce((preferences->>'disappear')::integer,0) INTO s FROM user_preferences WHERE user_id = NEW.sender_id; END IF;
 NEW.expires_at := NULL;
 IF s IN (3600,86400,604800,7776000) AND NEW.kind <> 'system' THEN NEW.expires_at := now() + make_interval(secs => s); END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER messages_set_expiry BEFORE INSERT ON public.messages FOR EACH ROW EXECUTE FUNCTION public.set_message_expiry();
CREATE OR REPLACE FUNCTION public.guard_read_receipt() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 IF coalesce((SELECT (preferences->>'readReceipts')::boolean FROM user_preferences WHERE user_id = NEW.user_id),true) = false THEN NEW.last_read_at := OLD.last_read_at; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER member_read_privacy BEFORE UPDATE OF last_read_at ON public.conversation_members FOR EACH ROW EXECUTE FUNCTION public.guard_read_receipt();
ALTER PUBLICATION supabase_realtime ADD TABLE public.user_preferences, public.conversation_preferences;

CREATE OR REPLACE FUNCTION public.validate_user_preferences() RETURNS trigger LANGUAGE plpgsql SET search_path = public AS $$
DECLARE k text; v jsonb;
BEGIN
 IF jsonb_typeof(NEW.preferences) <> 'object' THEN RAISE EXCEPTION 'invalid preferences'; END IF;
 FOR k,v IN SELECT key,value FROM jsonb_each(NEW.preferences) LOOP
 IF k IN ('highContrast','reducedMotion','notifications','sound','vibration','previews','dnd','autoImages','autoVideos','autoDocuments','readReceipts','translation') AND jsonb_typeof(v) <> 'boolean' THEN RAISE EXCEPTION 'invalid boolean preference'; END IF;
 IF k = 'disappear' AND v::text NOT IN ('0','86400','604800','7776000') THEN RAISE EXCEPTION 'invalid disappearing duration'; END IF;
 IF k = 'fontSize' AND (jsonb_typeof(v) <> 'number' OR (v::text)::numeric NOT BETWEEN 14 AND 22 OR (v::text)::numeric <> trunc((v::text)::numeric)) THEN RAISE EXCEPTION 'invalid font size'; END IF;
 IF k IN ('avatarVisibility','infoVisibility') AND v #>> '{}' NOT IN ('everyone','contacts','nobody') THEN RAISE EXCEPTION 'invalid visibility'; END IF;
 IF k = 'theme' AND v #>> '{}' NOT IN ('system','light','dark') THEN RAISE EXCEPTION 'invalid theme'; END IF;
 END LOOP;
 NEW.updated_at := now(); RETURN NEW;
END $$;
CREATE TRIGGER validate_preferences BEFORE INSERT OR UPDATE ON public.user_preferences FOR EACH ROW EXECUTE FUNCTION public.validate_user_preferences();
ALTER TABLE public.account_details ADD CONSTRAINT account_details_lengths CHECK(char_length(first_name)<=50 AND char_length(last_name)<=50 AND char_length(bio)<=200 AND char_length(phone)<=25);

CREATE OR REPLACE FUNCTION public.settings_assurance_ok() RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
 SELECT auth.uid() IS NOT NULL AND (coalesce(auth.jwt()->>'aal','aal1') = 'aal2' OR NOT EXISTS(SELECT 1 FROM auth.mfa_factors WHERE user_id = auth.uid() AND status = 'verified'))
$$;
REVOKE ALL ON FUNCTION public.settings_assurance_ok() FROM public, anon;
GRANT EXECUTE ON FUNCTION public.settings_assurance_ok() TO authenticated;
CREATE POLICY "mfa preference protection" ON public.user_preferences AS RESTRICTIVE FOR ALL TO authenticated USING (public.settings_assurance_ok()) WITH CHECK (public.settings_assurance_ok());
CREATE POLICY "mfa profile protection" ON public.profiles AS RESTRICTIVE FOR ALL TO authenticated USING (public.settings_assurance_ok()) WITH CHECK (public.settings_assurance_ok());
CREATE POLICY "mfa details protection" ON public.account_details AS RESTRICTIVE FOR ALL TO authenticated USING (public.settings_assurance_ok()) WITH CHECK (public.settings_assurance_ok());
CREATE POLICY "mfa messages protection" ON public.messages AS RESTRICTIVE FOR ALL TO authenticated USING (public.settings_assurance_ok()) WITH CHECK (public.settings_assurance_ok());
CREATE POLICY "mfa storage protection" ON storage.objects AS RESTRICTIVE FOR ALL TO authenticated USING (public.settings_assurance_ok()) WITH CHECK (public.settings_assurance_ok());
CREATE OR REPLACE FUNCTION public.guard_locked_hard_delete() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM public.profiles WHERE id = OLD.sender_id) AND (SELECT messages_locked FROM public.conversations WHERE id = OLD.conversation_id) THEN RAISE EXCEPTION 'messages locked'; END IF;
 RETURN OLD;
END $$;

ALTER POLICY "profiles readable by signed-in users" ON public.profiles
USING (id = auth.uid() OR public.is_contact(id, auth.uid()));

CREATE FUNCTION public.search_contact_profiles(_term text)
RETURNS TABLE (id uuid, username text, display_name text, avatar_url text)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = public AS $$
DECLARE term text := btrim(_term);
BEGIN
  IF NOT public.settings_assurance_ok() THEN
    RAISE EXCEPTION 'forbidden' USING ERRCODE = '42501';
  END IF;
  IF term IS NULL OR char_length(term) < 2 OR char_length(term) > 80 THEN
    RAISE EXCEPTION 'invalid search term' USING ERRCODE = '22023';
  END IF;
  RETURN QUERY
  SELECT p.id, p.username, p.display_name, NULL::text
  FROM public.profiles p
  WHERE p.id <> auth.uid()
    AND (strpos(lower(p.username), lower(term)) > 0
      OR strpos(lower(p.display_name), lower(term)) > 0)
  ORDER BY p.username, p.id
  LIMIT 20;
END $$;
REVOKE ALL ON FUNCTION public.search_contact_profiles(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.search_contact_profiles(text) TO authenticated;