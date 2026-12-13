package com.vhgintelligence.rag.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

/**
 * Tenant-owned data removal for terminal offboarding. Every statement is scoped by tenant id and
 * runs under the tenant RLS context, so a purged tenant can never touch another tenant's rows.
 */
@Repository
public class TenantPurgeRepository {

    public List<String> findStorageKeys(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.queryForList("""
                select storage_key
                  from documents
                 where tenant_id = ? and storage_key is not null
                """, String.class, tenantId);
    }

    public int deleteMemberRoles(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from tenant_member_roles where tenant_id = ?", tenantId);
    }

    public int deleteDocumentAudienceRoles(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from document_audience_roles where tenant_id = ?", tenantId);
    }

    public int deleteChunks(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from chunks where tenant_id = ?", tenantId);
    }

    public int deleteOutboxEvents(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from outbox_events where tenant_id = ?", tenantId);
    }

    public int deleteDocuments(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from documents where tenant_id = ?", tenantId);
    }

    public int deleteMembers(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from tenant_members where tenant_id = ?", tenantId);
    }

    public int deleteRoles(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.update("delete from tenant_roles where tenant_id = ?", tenantId);
    }
}
