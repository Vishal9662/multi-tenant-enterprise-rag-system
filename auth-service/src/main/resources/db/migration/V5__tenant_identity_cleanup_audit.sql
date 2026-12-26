-- V5: allow tenant identity cleanup audit events (D33 slice 3).
-- Rebuild the append-only audit table to extend the checked event-type list.

CREATE TABLE identity_audit_events_v5 (
    id            UUID PRIMARY KEY,
    event_type    VARCHAR(40) NOT NULL CHECK (event_type IN (
        'INVITATION_CREATED', 'INVITATION_EMAIL_SENT', 'INVITATION_EMAIL_FAILED',
        'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_EXPIRED',
        'ROLE_CREATED', 'MEMBERSHIP_ACTIVATED', 'MEMBERSHIP_DISABLED',
        'MEMBERSHIP_REMOVED', 'MEMBERSHIP_ROLES_UPDATED', 'TENANT_IDENTITY_CLEANUP')),
    tenant_id     UUID,
    invitation_id UUID,
    user_id       UUID,
    actor_user_id UUID,
    role_id       UUID,
    reason        VARCHAR(80),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

INSERT INTO identity_audit_events_v5
    (id, event_type, tenant_id, invitation_id, user_id, actor_user_id, role_id, reason, created_at)
SELECT id, event_type, tenant_id, invitation_id, user_id, actor_user_id, role_id, reason, created_at
FROM identity_audit_events;

DROP TABLE identity_audit_events;

ALTER TABLE identity_audit_events_v5 RENAME TO identity_audit_events;

CREATE INDEX identity_audit_events_tenant_idx ON identity_audit_events (tenant_id, created_at DESC);
CREATE INDEX identity_audit_events_invitation_idx ON identity_audit_events (invitation_id);
