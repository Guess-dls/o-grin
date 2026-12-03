CREATE OR REPLACE FUNCTION public.delete_message_for_everyone(_msg uuid)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE me uuid := auth.uid(); m record; locked boolean;
BEGIN
  IF me IS NULL THEN RAISE EXCEPTION 'not authenticated'; END IF;
  SELECT * INTO m FROM public.messages WHERE id = _msg;
  IF m IS NULL OR m.sender_id <> me OR m.kind <> 'user' THEN RAISE EXCEPTION 'forbidden' USING ERRCODE = '42501'; END IF;
  SELECT messages_locked INTO locked FROM public.conversations WHERE id = m.conversation_id FOR SHARE;
  IF locked THEN RAISE EXCEPTION 'messages locked' USING ERRCODE = 'P0001', HINT = 'locked'; END IF;
  IF m.deleted_at IS NOT NULL THEN RETURN; END IF;
  UPDATE public.messages SET deleted_at = now(), body = '[Message supprimé]', attachment_path = NULL, attachment_kind = NULL,
    attachment_name = NULL, attachment_size = NULL WHERE id = _msg;
  IF m.attachment_path IS NOT NULL THEN
    DELETE FROM storage.objects WHERE bucket_id = 'attachments' AND name = m.attachment_path;
  END IF;
END $$;