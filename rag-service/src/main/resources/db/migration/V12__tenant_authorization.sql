-- Tenant authorization (v1, DB-managed). Tenant-owned tables; RLS fail-closed.
-- Identity is canonicalized as (issuer, subject) from validated JWT; email is display/invite metadata.

CREATE TABLE tenant_roles (
    id          UUID        PRIMARY KEY,
    tenant_id   UUID        NOT NULL,
    name        TEXT        NOT NULL CHECK (length(btrim(name)) > 0 AND length(name) <= 100),
    description TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT tenant_roles_tenant_id_id_key UNIQUE (tenant_id, id),
    CONSTRAINT tenant_roles_tenant_name_key UNIQUE (tenant_id, name)
);

CREATE INDEX tenant_roles_tenant_idx ON tenant_roles (tenant_id);

ALTER TABLE tenant_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_roles FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_roles_select ON tenant_roles FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_roles_insert ON tenant_roles FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_roles_update ON tenant_roles FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_roles_delete ON tenant_roles FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Pre-provisioned tenant membership. A user authenticates via IdP; VHG authorizes by matching
-- (tenant_id, issuer, subject). No VHG passwords.
CREATE TABLE tenant_members (
    id           UUID        PRIMARY KEY,
    tenant_id    UUID        NOT NULL,
    issuer       TEXT        NOT NULL CHECK (length(btrim(issuer)) > 0),
    subject      TEXT        NOT NULL CHECK (length(btrim(subject)) > 0),
    email        TEXT,
    display_name TEXT,
    status       TEXT        NOT NULL CHECK (status IN ('INVITED', 'ACTIVE', 'DISABLED')),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by   TEXT        NOT NULL CHECK (length(btrim(created_by)) > 0),
    updated_by   TEXT        NOT NULL CHECK (length(btrim(updated_by)) > 0),
    CONSTRAINT tenant_members_tenant_id_id_key UNIQUE (tenant_id, id),
    CONSTRAINT tenant_members_identity_key UNIQUE (tenant_id, issuer, subject)
);

CREATE INDEX tenant_members_tenant_idx ON tenant_members (tenant_id, status);
CREATE UNIQUE INDEX tenant_members_tenant_email_idx ON tenant_members (tenant_id, lower(email))
    WHERE email IS NOT NULL;

ALTER TABLE tenant_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_members FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_members_select ON tenant_members FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_members_insert ON tenant_members FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_members_update ON tenant_members FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_members_delete ON tenant_members FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE TABLE tenant_member_roles (
    tenant_id  UUID        NOT NULL,
    member_id  UUID        NOT NULL,
    role_id    UUID        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by TEXT        NOT NULL CHECK (length(btrim(created_by)) > 0),
    PRIMARY KEY (tenant_id, member_id, role_id),
    CONSTRAINT tenant_member_roles_member_fk FOREIGN KEY (tenant_id, member_id)
        REFERENCES tenant_members (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT tenant_member_roles_role_fk FOREIGN KEY (tenant_id, role_id)
        REFERENCES tenant_roles (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX tenant_member_roles_tenant_member_idx ON tenant_member_roles (tenant_id, member_id);
CREATE INDEX tenant_member_roles_tenant_role_idx ON tenant_member_roles (tenant_id, role_id);

ALTER TABLE tenant_member_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_member_roles FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_member_roles_select ON tenant_member_roles FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_member_roles_insert ON tenant_member_roles FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_member_roles_update ON tenant_member_roles FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tenant_member_roles_delete ON tenant_member_roles FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Explicit document audience (v1: roles). A document is visible only when the requesting user's
-- effective tenant roles intersect this grant set. No implicit all-tenant default.
CREATE TABLE document_audience_roles (
    tenant_id   UUID        NOT NULL,
    document_id UUID        NOT NULL,
    role_id     UUID        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  TEXT        NOT NULL CHECK (length(btrim(created_by)) > 0),
    PRIMARY KEY (tenant_id, document_id, role_id),
    CONSTRAINT document_audience_roles_document_fk FOREIGN KEY (tenant_id, document_id)
        REFERENCES documents (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT document_audience_roles_role_fk FOREIGN KEY (tenant_id, role_id)
        REFERENCES tenant_roles (tenant_id, id) ON DELETE RESTRICT
);

CREATE INDEX document_audience_roles_tenant_role_idx ON document_audience_roles (tenant_id, role_id);
CREATE INDEX document_audience_roles_tenant_document_idx ON document_audience_roles (tenant_id, document_id);

ALTER TABLE document_audience_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE document_audience_roles FORCE ROW LEVEL SECURITY;

CREATE POLICY document_audience_roles_select ON document_audience_roles FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY document_audience_roles_insert ON document_audience_roles FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY document_audience_roles_update ON document_audience_roles FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY document_audience_roles_delete ON document_audience_roles FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
