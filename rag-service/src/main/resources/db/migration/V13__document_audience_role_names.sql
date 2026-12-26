-- D33: tenant roles and memberships are owned by auth-service. Document audiences store the
-- canonical uppercase role name validated from the token's tenant_roles claim; the legacy V12
-- membership catalog is removed from rag-service.

ALTER TABLE document_audience_roles ADD COLUMN role_name TEXT;

UPDATE document_audience_roles dar
   SET role_name = upper(btrim(r.name))
  FROM tenant_roles r
 WHERE r.id = dar.role_id
   AND r.tenant_id = dar.tenant_id;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM document_audience_roles
         WHERE role_name IS NULL OR length(btrim(role_name)) = 0
    ) THEN
        RAISE EXCEPTION 'document_audience_roles contains an audience with no resolvable tenant role';
    END IF;
END $$;

-- Collapse case variants that canonicalize to the same role name on the same document.
DELETE FROM document_audience_roles a
 USING document_audience_roles b
 WHERE a.tenant_id = b.tenant_id
   AND a.document_id = b.document_id
   AND a.role_name = b.role_name
   AND a.ctid > b.ctid;

ALTER TABLE document_audience_roles DROP CONSTRAINT document_audience_roles_role_fk;
DROP INDEX document_audience_roles_tenant_role_idx;
ALTER TABLE document_audience_roles DROP CONSTRAINT document_audience_roles_pkey;
ALTER TABLE document_audience_roles DROP COLUMN role_id;

ALTER TABLE document_audience_roles ALTER COLUMN role_name SET NOT NULL;
ALTER TABLE document_audience_roles
    ADD CONSTRAINT document_audience_roles_pkey PRIMARY KEY (tenant_id, document_id, role_name);
ALTER TABLE document_audience_roles
    ADD CONSTRAINT document_audience_roles_role_name_canonical
    CHECK (role_name = upper(btrim(role_name)) AND length(role_name) BETWEEN 1 AND 100);
CREATE INDEX document_audience_roles_tenant_role_idx
    ON document_audience_roles (tenant_id, role_name);

DROP TABLE tenant_member_roles;
DROP TABLE tenant_members;
DROP TABLE tenant_roles;
