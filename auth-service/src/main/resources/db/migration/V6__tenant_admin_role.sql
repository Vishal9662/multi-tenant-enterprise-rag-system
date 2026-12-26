-- V6: seed the built-in tenant administrator role (D33).
-- Roles are global across tenants. A built-in role has no tenant-scoped ROLE_CREATED audit event,
-- so tenant offboarding cleanup never deletes it.
INSERT INTO roles (id, scope, name, description)
VALUES ('00000000-0000-0000-0000-000000000002', 'TENANT', 'TENANT_ADMIN', 'Tenant administrator')
ON CONFLICT DO NOTHING;
