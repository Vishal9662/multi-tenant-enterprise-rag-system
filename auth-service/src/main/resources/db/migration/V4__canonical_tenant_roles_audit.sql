-- V4: canonical TENANT role names (D33) and membership/role identity audit events.

-- Tenant role names are canonical uppercase. Pick one legacy row as the canonical target when no
-- canonical twin exists yet, then merge remaining case variants into the canonical row.
UPDATE roles
SET name = upper(btrim(name))
WHERE scope = 'TENANT'
  AND name <> upper(btrim(name))
  AND NOT EXISTS (
      SELECT 1 FROM roles canonical
      WHERE canonical.scope = 'TENANT' AND canonical.name = upper(btrim(roles.name))
  )
  AND NOT EXISTS (
      SELECT 1 FROM roles earlier
      WHERE earlier.scope = 'TENANT'
        AND upper(btrim(earlier.name)) = upper(btrim(roles.name))
        AND earlier.id < roles.id
  );

-- Preserve any legacy mixed-case role assignments by merging them into their canonical twin.
INSERT INTO membership_roles (membership_id, role_id, assigned_at)
SELECT mr.membership_id, canonical.id, mr.assigned_at
FROM membership_roles mr
JOIN roles legacy ON legacy.id = mr.role_id
JOIN roles canonical
  ON canonical.scope = 'TENANT'
 AND canonical.name = upper(btrim(legacy.name))
 AND canonical.id <> legacy.id
WHERE legacy.scope = 'TENANT'
  AND legacy.name <> upper(btrim(legacy.name))
  AND NOT EXISTS (
      SELECT 1 FROM membership_roles existing
      WHERE existing.membership_id = mr.membership_id
        AND existing.role_id = canonical.id
  );

INSERT INTO invitation_roles (invitation_id, role_id)
SELECT ir.invitation_id, canonical.id
FROM invitation_roles ir
JOIN roles legacy ON legacy.id = ir.role_id
JOIN roles canonical
  ON canonical.scope = 'TENANT'
 AND canonical.name = upper(btrim(legacy.name))
 AND canonical.id <> legacy.id
WHERE legacy.scope = 'TENANT'
  AND legacy.name <> upper(btrim(legacy.name))
  AND NOT EXISTS (
      SELECT 1 FROM invitation_roles existing
      WHERE existing.invitation_id = ir.invitation_id
        AND existing.role_id = canonical.id
  );

DELETE FROM membership_roles
WHERE role_id IN (
    SELECT legacy.id FROM roles legacy
    WHERE legacy.scope = 'TENANT'
      AND legacy.name <> upper(btrim(legacy.name))
      AND EXISTS (
          SELECT 1 FROM roles canonical
          WHERE canonical.scope = 'TENANT'
            AND canonical.name = upper(btrim(legacy.name))
            AND canonical.id <> legacy.id
      )
);

DELETE FROM invitation_roles
WHERE role_id IN (
    SELECT legacy.id FROM roles legacy
    WHERE legacy.scope = 'TENANT'
      AND legacy.name <> upper(btrim(legacy.name))
      AND EXISTS (
          SELECT 1 FROM roles canonical
          WHERE canonical.scope = 'TENANT'
            AND canonical.name = upper(btrim(legacy.name))
            AND canonical.id <> legacy.id
      )
);

DELETE FROM roles legacy
WHERE legacy.scope = 'TENANT'
  AND legacy.name <> upper(btrim(legacy.name))
  AND EXISTS (
      SELECT 1 FROM roles canonical
      WHERE canonical.scope = 'TENANT'
        AND canonical.name = upper(btrim(legacy.name))
        AND canonical.id <> legacy.id
  );

UPDATE roles
SET name = upper(btrim(name))
WHERE scope = 'TENANT'
  AND name <> upper(btrim(name));

ALTER TABLE roles ADD CONSTRAINT roles_tenant_name_canonical
    CHECK (scope <> 'TENANT' OR name = upper(btrim(name)));

-- Extend the append-only identity audit with role and membership management events.
CREATE TABLE identity_audit_events_v4 (
    id            UUID PRIMARY KEY,
    event_type    VARCHAR(40) NOT NULL CHECK (event_type IN (
        'INVITATION_CREATED', 'INVITATION_EMAIL_SENT', 'INVITATION_EMAIL_FAILED',
        'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_EXPIRED',
        'ROLE_CREATED', 'MEMBERSHIP_ACTIVATED', 'MEMBERSHIP_DISABLED',
        'MEMBERSHIP_REMOVED', 'MEMBERSHIP_ROLES_UPDATED')),
    tenant_id     UUID,
    invitation_id UUID,
    user_id       UUID,
    actor_user_id UUID,
    role_id       UUID,
    reason        VARCHAR(80),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

INSERT INTO identity_audit_events_v4
    (id, event_type, tenant_id, invitation_id, user_id, actor_user_id, reason, created_at)
SELECT id, event_type, tenant_id, invitation_id, user_id, actor_user_id, reason, created_at
FROM identity_audit_events;

DROP TABLE identity_audit_events;

ALTER TABLE identity_audit_events_v4 RENAME TO identity_audit_events;

CREATE INDEX identity_audit_events_tenant_idx ON identity_audit_events (tenant_id, created_at DESC);
CREATE INDEX identity_audit_events_invitation_idx ON identity_audit_events (invitation_id);
