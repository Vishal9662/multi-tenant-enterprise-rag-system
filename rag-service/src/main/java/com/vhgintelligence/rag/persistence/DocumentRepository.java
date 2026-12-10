package com.vhgintelligence.rag.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {

    private static final RowMapper<DocumentRecord> DOCUMENT_ROW_MAPPER = (rs, rowNum) ->
            new DocumentRecord(
                    rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getString("filename"),
                    rs.getString("content_type"),
                    rs.getLong("size_bytes"),
                    DocumentStatus.valueOf(rs.getString("status")),
                    rs.getString("storage_key"),
                    rs.getString("failure_reason"),
                    rs.getString("content_sha256"));

    public void insert(JdbcOperations jdbc, DocumentRecord document) {
        jdbc.update("""
                insert into documents
                    (id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                     content_sha256)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                document.id(), document.tenantId(), document.filename(), document.contentType(),
                document.sizeBytes(), document.status().name(), document.storageKey(),
                document.contentSha256());
    }

    public Optional<DocumentRecord> findById(JdbcOperations jdbc, UUID tenantId, UUID documentId) {
        return jdbc.query("""
                select id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                       failure_reason, content_sha256
                  from documents
                 where tenant_id = ? and id = ?
                """, DOCUMENT_ROW_MAPPER, tenantId, documentId).stream().findFirst();
    }

    public Optional<DocumentRecord> findActiveByContentHash(JdbcOperations jdbc, UUID tenantId,
                                                            String contentSha256) {
        return jdbc.query("""
                select id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                       failure_reason, content_sha256
                  from documents
                 where tenant_id = ? and content_sha256 = ?
                   and status not in ('DELETED', 'FAILED')
                 order by created_at desc, id
                 limit 1
                """, DOCUMENT_ROW_MAPPER, tenantId, contentSha256).stream().findFirst();
    }

    public java.util.List<DocumentRecord> findAll(JdbcOperations jdbc, UUID tenantId) {
        return jdbc.query("""
                select id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                       failure_reason, content_sha256
                  from documents
                 where tenant_id = ?
                 order by created_at desc
                """, DOCUMENT_ROW_MAPPER, tenantId);
    }

    public boolean updateStatus(JdbcOperations jdbc, UUID tenantId, UUID documentId,
                                DocumentStatus status, String failureReason) {
        return jdbc.update("""
                update documents
                   set status = ?, failure_reason = ?, updated_at = now()
                 where tenant_id = ? and id = ?
                """, status.name(), failureReason, tenantId, documentId) == 1;
    }

    public int deleteChunks(JdbcOperations jdbc, UUID tenantId, UUID documentId) {
        return jdbc.update("delete from chunks where tenant_id = ? and document_id = ?",
                tenantId, documentId);
    }
}
