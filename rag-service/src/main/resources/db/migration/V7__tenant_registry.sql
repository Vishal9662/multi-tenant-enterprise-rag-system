-- Tenant lifecycle registry (ADR-0001 pool model, tenant onboarding design).
--
-- This table is global, not tenant-owned: it is the authority that decides whether a tenant_id
-- from a validated token may be used at all. It therefore has no tenant_id column and no RLS
-- policy. Access is deliberately narrow: request-path lookup by primary key, plus explicit admin
-- operations. The application role has DML through the bootstrap default privileges; migrations
-- and DDL remain owned by the schema owner.
CREATE TABLE tenants (
    id          UUID        PRIMARY KEY,
    slug        TEXT        NOT NULL UNIQUE
        CHECK (slug ~ '^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$'),
    name        TEXT        NOT NULL CHECK (length(btrim(name)) > 0),
    status      TEXT        NOT NULL
        CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETED')),
    external_id TEXT        UNIQUE,
    version     INTEGER     NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ,
    created_by  TEXT        NOT NULL CHECK (length(btrim(created_by)) > 0),
    updated_by  TEXT        NOT NULL CHECK (length(btrim(updated_by)) > 0),
    CONSTRAINT tenants_deleted_at_consistent CHECK (
        (status = 'DELETED' AND deleted_at IS NOT NULL)
        OR (status <> 'DELETED' AND deleted_at IS NULL)
    )
);

CREATE INDEX tenants_status_idx ON tenants (status);

-- Append-only operator/security trail. Tenant rows are never physically removed, so the foreign key
-- keeps the history attached to the lifecycle registry. Audit rows are not deleted with tenant data.
CREATE TABLE tenant_audit_events (
    id             UUID        PRIMARY KEY,
    tenant_id      UUID        NOT NULL REFERENCES tenants (id) ON DELETE RESTRICT,
    actor_subject  TEXT        NOT NULL CHECK (length(btrim(actor_subject)) > 0),
    action         TEXT        NOT NULL
        CHECK (action IN ('CREATE', 'SUSPEND', 'RESTORE', 'OFFBOARD_REQUEST', 'OFFBOARD_COMPLETE')),
    from_status    TEXT,
    to_status      TEXT,
    reason         TEXT,
    correlation_id TEXT        NOT NULL CHECK (length(btrim(correlation_id)) > 0),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX tenant_audit_tenant_created_idx
    ON tenant_audit_events (tenant_id, created_at DESC);
