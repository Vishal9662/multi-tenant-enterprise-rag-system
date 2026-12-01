package com.vhgintelligence.rag.persistence;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {

    public void insertDocumentStored(JdbcOperations jdbc, UUID tenantId, UUID documentId) {
        jdbc.update("""
                insert into outbox_events (id, tenant_id, document_id, event_type, payload)
                values (?, ?, ?, 'DOCUMENT_STORED', jsonb_build_object('documentId', ?::text))
                """, UUID.randomUUID(), tenantId, documentId, documentId);
    }
}
