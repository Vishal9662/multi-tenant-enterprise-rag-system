package com.vhgintelligence.rag.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

/**
 * Stores explicit document audience role names. The role catalog and memberships live in
 * auth-service; here the names are authoritative because they were validated against the caller's
 * validated {@code tenant_roles} claim.
 */
@Repository
public class DocumentAudienceRepository {

    public void insertRoles(JdbcOperations jdbc, UUID tenantId, UUID documentId,
                            List<String> roleNames, String actor) {
        for (String roleName : roleNames) {
            jdbc.update("""
                    insert into document_audience_roles
                        (tenant_id, document_id, role_name, created_at, created_by)
                    values (?, ?, ?, now(), ?)
                    on conflict do nothing
                    """, tenantId, documentId, roleName, actor);
        }
    }
}
