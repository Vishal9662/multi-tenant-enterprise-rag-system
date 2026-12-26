-- V7: server-side tenant selection for users with multiple ACTIVE memberships (D28 Phase 2).
-- The selection is validated against ACTIVE memberships on every token issuance and is never
-- trusted from a client header. Clearing/invalid selections simply omit tenant claims.
ALTER TABLE users ADD COLUMN selected_tenant_id UUID;

-- Extend the append-only identity audit with tenant selection events.
CREATE TABLE identity_audit_events_v7 (
    id            UUID PRIMARY KEY,
    event_type    VARCHAR(40) NOT NULL CHECK (event_type IN (
        'INVITATION_CREATED', 'INVITATION_EMAIL_SENT', 'INVITATION_EMAIL_FAILED',
        'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_EXPIRED',
        'ROLE_CREATED', 'MEMBERSHIP_ACTIVATED', 'MEMBERSHIP_DISABLED',
        'MEMBERSHIP_REMOVED', 'MEMBERSHIP_ROLES_UPDATED', 'TENANT_IDENTITY_CLEANUP',
        'TENANT_SELECTED')),
    tenant_id     UUID,
    invitation_id UUID,
    user_id       UUID,
    actor_user_id UUID,
    role_id       UUID,
    reason        VARCHAR(80),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

INSERT INTO identity_audit_events_v7
    (id, event_type, tenant_id, invitation_id, user_id, actor_user_id, role_id, reason, created_at)
SELECT id, event_type, tenant_id, invitation_id, user_id, actor_user_id, role_id, reason, created_at
FROM identity_audit_events;

DROP TABLE identity_audit_events;

ALTER TABLE identity_audit_events_v7 RENAME TO identity_audit_events;

CREATE INDEX identity_audit_events_tenant_idx ON identity_audit_events (tenant_id, created_at DESC);
CREATE INDEX identity_audit_events_invitation_idx ON identity_audit_events (invitation_id);
