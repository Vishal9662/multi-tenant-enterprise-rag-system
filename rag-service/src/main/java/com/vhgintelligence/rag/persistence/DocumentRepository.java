package com.vhgintelligence.rag.persistence;

import java.util.List;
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
                    rs.getString("content_sha256"),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant());

    public void insert(JdbcOperations jdbc, DocumentRecord document) {
        jdbc.update("""
                insert into documents
                    (id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                     content_sha256)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, document.id(), document.tenantId(), document.filename(),
                document.contentType(), document.sizeBytes(), document.status().name(),
                document.storageKey(), document.contentSha256());
    }

    public boolean updateStatus(JdbcOperations jdbc, UUID tenantId, UUID documentId,
                                DocumentStatus status, String failureReason) {
        int updated = jdbc.update("""
                update documents
                   set status = ?, failure_reason = ?, updated_at = now()
                 where tenant_id = ? and id = ?
                """, status.name(), failureReason, tenantId, documentId);
        return updated == 1;
    }

    public Optional<DocumentRecord> findById(JdbcOperations jdbc, UUID tenantId, UUID documentId) {
        return jdbc.query("""
                select id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                       failure_reason, content_sha256, created_at, updated_at
                  from documents
                 where tenant_id = ? and id = ?
                """, DOCUMENT_ROW_MAPPER, tenantId, documentId).stream().findFirst();
    }

    public Optional<DocumentRecord> findByIdForUser(JdbcOperations jdbc, UUID tenantId, UUID documentId, List<String> roles) {
        if (roles == null || roles.isEmpty()) return Optional.empty();
        String placeholders = String.join(",", roles.stream().map(r -> "?").toList());
        Object[] args = new Object[3 + roles.size()];
        args[0] = tenantId; args[1] = documentId; args[2] = tenantId;
        for (int i = 0; i < roles.size(); i++) args[3 + i] = roles.get(i);
        return jdbc.query("""
                select d.id, d.tenant_id, d.filename, d.content_type, d.size_bytes, d.status, d.storage_key,
                       d.failure_reason, d.content_sha256, d.created_at, d.updated_at
                  from documents d
                 where d.tenant_id = ? and d.id = ?
                   and exists (
                       select 1 from document_audience_roles dar
                       join tenant_roles r on r.id = dar.role_id and r.tenant_id = dar.tenant_id
                      where dar.tenant_id = ? and dar.document_id = d.id and r.name in (%s))
                """.formatted(placeholders), DOCUMENT_ROW_MAPPER, args).stream().findFirst();
    }

    public Optional<DocumentRecord> findActiveByContentHash(JdbcOperations jdbc, UUID tenantId,
                                                            String contentSha256) {
        return jdbc.query("""
                select id, tenant_id, filename, content_type, size_bytes, status, storage_key,
                       failure_reason, content_sha256, created_at, updated_at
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
                       failure_reason, content_sha256, created_at, updated_at
                  from documents
                 where tenant_id = ?
                 order by created_at desc
                """, DOCUMENT_ROW_MAPPER, tenantId);
    }

    public java.util.List<DocumentRecord> findAllForUser(JdbcOperations jdbc, UUID tenantId, List<String> roles) {
        if (roles == null || roles.isEmpty()) return java.util.List.of();
        String placeholders = String.join(",", roles.stream().map(r -> "?").toList());
        Object[] args = new Object[2 + roles.size()];
        args[0] = tenantId; args[1] = tenantId;
        for (int i = 0; i < roles.size(); i++) args[2 + i] = roles.get(i);
        return jdbc.query("""
                select distinct d.id, d.tenant_id, d.filename, d.content_type, d.size_bytes, d.status, d.storage_key,
                       d.failure_reason, d.content_sha256, d.created_at, d.updated_at
                  from documents d
                  join document_audience_roles dar on dar.document_id = d.id and dar.tenant_id = d.tenant_id
                  join tenant_roles r on r.id = dar.role_id and r.tenant_id = dar.tenant_id
                 where d.tenant_id = ? and dar.tenant_id = ? and r.name in (%s)
                 order by d.created_at desc
                """.formatted(placeholders), DOCUMENT_ROW_MAPPER, args);
    }

    public void deleteChunks(JdbcOperations jdbc, UUID tenantId, UUID documentId) {
        jdbc.update("delete from chunks where tenant_id = ? and document_id = ?",
                tenantId, documentId);
    }
}
