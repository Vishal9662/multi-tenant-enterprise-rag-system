-- The application role cannot scan all tenant rows. These narrow SECURITY DEFINER functions let
-- the outbox relay claim opaque event metadata globally while normal table access stays tenant-RLS
-- protected. The owner-only policies apply only inside these functions (or to the schema owner).
CREATE POLICY outbox_owner_select ON outbox_events FOR SELECT
    USING (current_user = pg_get_userbyid(
        (SELECT relowner FROM pg_class WHERE oid = 'public.outbox_events'::regclass)));
CREATE POLICY outbox_owner_update ON outbox_events FOR UPDATE
    USING (current_user = pg_get_userbyid(
        (SELECT relowner FROM pg_class WHERE oid = 'public.outbox_events'::regclass)))
    WITH CHECK (current_user = pg_get_userbyid(
        (SELECT relowner FROM pg_class WHERE oid = 'public.outbox_events'::regclass)));

CREATE FUNCTION claim_outbox_event()
RETURNS TABLE (id UUID, tenant_id UUID, document_id UUID, event_type TEXT, payload JSONB)
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
    WITH candidate AS (
        SELECT oe.id
          FROM public.outbox_events oe
         WHERE oe.published_at IS NULL
           AND oe.available_at <= now()
         ORDER BY oe.created_at, oe.id
         FOR UPDATE SKIP LOCKED
         LIMIT 1
    )
    UPDATE public.outbox_events oe
       SET attempts = oe.attempts + 1,
           available_at = now() + interval '2 minutes'
      FROM candidate c
     WHERE oe.id = c.id
    RETURNING oe.id, oe.tenant_id, oe.document_id, oe.event_type, oe.payload
$$;

CREATE FUNCTION mark_outbox_published(event_id UUID)
RETURNS BOOLEAN
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
    WITH updated AS (
        UPDATE public.outbox_events oe
           SET published_at = now()
         WHERE oe.id = event_id AND oe.published_at IS NULL
        RETURNING 1
    )
    SELECT EXISTS (SELECT 1 FROM updated)
$$;

CREATE FUNCTION defer_outbox_event(event_id UUID)
RETURNS BOOLEAN
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
    WITH updated AS (
        UPDATE public.outbox_events oe
           SET available_at = now() + make_interval(secs =>
               least(900, (5 * power(2, least(oe.attempts, 8)))::integer))
         WHERE oe.id = event_id AND oe.published_at IS NULL
        RETURNING 1
    )
    SELECT EXISTS (SELECT 1 FROM updated)
$$;

REVOKE ALL ON FUNCTION claim_outbox_event() FROM PUBLIC;
REVOKE ALL ON FUNCTION mark_outbox_published(UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION defer_outbox_event(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION claim_outbox_event() TO vhg_app;
GRANT EXECUTE ON FUNCTION mark_outbox_published(UUID) TO vhg_app;
GRANT EXECUTE ON FUNCTION defer_outbox_event(UUID) TO vhg_app;
