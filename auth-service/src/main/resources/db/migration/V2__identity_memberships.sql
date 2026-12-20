-- V2: VHG identity membership model (D28). Control-plane data in auth schema.
-- Roles are stable names used in VHG-issued tokens (tenant_roles / platform roles).

CREATE TABLE roles (
    id          UUID PRIMARY KEY,
    scope       VARCHAR(20) NOT NULL CHECK (scope IN ('TENANT', 'PLATFORM')),
    name        VARCHAR(100) NOT NULL CHECK (length(btrim(name)) > 0),
    description VARCHAR(500),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    UNIQUE (scope, name)
);

CREATE TABLE tenant_memberships (
    id         UUID PRIMARY KEY,
    tenant_id  UUID NOT NULL,
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    status     VARCHAR(20) NOT NULL CHECK (status IN ('INVITED', 'ACTIVE', 'DISABLED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, user_id)
);
CREATE INDEX tenant_memberships_user_idx ON tenant_memberships (user_id, status);
CREATE INDEX tenant_memberships_tenant_idx ON tenant_memberships (tenant_id, status);

CREATE TABLE membership_roles (
    membership_id UUID NOT NULL REFERENCES tenant_memberships(id) ON DELETE CASCADE,
    role_id       UUID NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    assigned_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    PRIMARY KEY (membership_id, role_id)
);

CREATE TABLE platform_memberships (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_id    UUID NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    assigned_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_id)
);

-- Invitation token is stored hashed; plaintext is shown only once at creation time.
CREATE TABLE invitations (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL,
    email          VARCHAR(320) NOT NULL CHECK (email = lower(btrim(email))),
    token_hash     VARCHAR(128) NOT NULL UNIQUE,
    status         VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REVOKED')),
    invited_by     UUID REFERENCES users(id) ON DELETE SET NULL,
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    accepted_at    TIMESTAMP WITH TIME ZONE,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX invitations_tenant_email_idx ON invitations (tenant_id, email, status);
CREATE INDEX invitations_email_idx ON invitations (email, status);

CREATE TABLE invitation_roles (
    invitation_id UUID NOT NULL REFERENCES invitations(id) ON DELETE CASCADE,
    role_id       UUID NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    PRIMARY KEY (invitation_id, role_id)
);

-- Seed platform admin role used by existing gateway/service admin checks.
INSERT INTO roles (id, scope, name, description)
VALUES ('00000000-0000-0000-0000-000000000001', 'PLATFORM', 'vhg-platform-admin', 'VHG platform administrator');
