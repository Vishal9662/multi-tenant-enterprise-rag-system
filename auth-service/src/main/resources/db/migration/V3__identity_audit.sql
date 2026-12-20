-- V3: append-only identity audit (D28). Control-plane data in the auth schema.
-- No FK to invitations/users: audit rows must survive account cleanup and failed sends,
-- and the application role is granted INSERT/SELECT only by 02-auth-role.sh.
CREATE TABLE identity_audit_events (
    id            UUID PRIMARY KEY,
    event_type    VARCHAR(40) NOT NULL CHECK (event_type IN (
        'INVITATION_CREATED', 'INVITATION_EMAIL_SENT', 'INVITATION_EMAIL_FAILED',
        'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_EXPIRED')),
    tenant_id     UUID,
    invitation_id UUID,
    user_id       UUID,
    actor_user_id UUID,
    -- Coarse, fixed reason codes only. Never store tokens, raw exceptions, or message bodies.
    reason        VARCHAR(80),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX identity_audit_events_tenant_idx ON identity_audit_events (tenant_id, created_at DESC);
CREATE INDEX identity_audit_events_invitation_idx ON identity_audit_events (invitation_id);
