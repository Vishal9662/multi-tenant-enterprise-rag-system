-- Phase 2: tenant-owned document metadata (ADR-0001 — pool model with RLS).
--
-- Checklist for every tenant-owned table (ADR-0001):
--   1. tenant_id UUID NOT NULL as the leading column of the access indexes
--   2. RLS enabled (and forced, so a non-superuser owner is constrained too)
--   3. one policy per command comparing tenant_id to app.tenant_id
--   4. a policy test that runs as the non-owner application role
--
-- Fail-closed note: app.tenant_id is read with current_setting(..., true), which returns NULL when
-- the setting was never defined. nullif(..., '') is required as well: PostgreSQL reverts a custom
-- setting to the empty string (not NULL) when a SET LOCAL transaction ends, so a pooled connection
-- that served one tenant must not fail the uuid cast or, worse, match anything. A malformed value
-- fails the cast and errors loudly, which is the behaviour we want.

CREATE TABLE documents (
    id           UUID        PRIMARY KEY,
    tenant_id    UUID        NOT NULL,
    filename     TEXT        NOT NULL,
    content_type TEXT        NOT NULL,
    size_bytes   BIGINT      NOT NULL CHECK (size_bytes >= 0),
    -- Lifecycle states are still being designed (plan: document lifecycle). Kept as text so
    -- Phase 3 can introduce the state machine as a CHECK without rewriting the table.
    status       TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Leading tenant_id keeps every tenant-scoped query on one index and prevents a scan that
-- would rely on the RLS policy alone.
CREATE INDEX documents_tenant_created_idx ON documents (tenant_id, created_at DESC);

ALTER TABLE documents ENABLE ROW LEVEL SECURITY;
-- Without FORCE, the table owner would silently bypass every policy below.
ALTER TABLE documents FORCE ROW LEVEL SECURITY;

CREATE POLICY documents_select ON documents
    FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY documents_insert ON documents
    FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY documents_update ON documents
    FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY documents_delete ON documents
    FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
