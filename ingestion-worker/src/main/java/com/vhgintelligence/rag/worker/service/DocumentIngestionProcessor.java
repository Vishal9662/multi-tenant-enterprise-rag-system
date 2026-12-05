package com.vhgintelligence.rag.worker.service;

import com.vhgintelligence.rag.persistence.DocumentRecord;
import com.vhgintelligence.rag.persistence.DocumentRepository;
import com.vhgintelligence.rag.persistence.DocumentStatus;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.worker.dto.DocumentStoredEvent;
import com.vhgintelligence.rag.worker.embedding.EmbeddingClient;
import com.vhgintelligence.rag.worker.persistence.ChunkRepository;
import com.vhgintelligence.rag.worker.persistence.ChunkRepository.DocumentChunk;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Service;

@Service
public class DocumentIngestionProcessor {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionProcessor.class);
    private static final int EMBEDDING_BATCH_SIZE = 16;
    private static final String FAILURE_REASON = "INGESTION_FAILURE";

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final DocumentObjectStore objectStore;
    private final DocumentChunker chunker;
    private final EmbeddingClient embeddingClient;
    private final String topic;

    public DocumentIngestionProcessor(TenantJdbcExecutor tenantJdbcExecutor,
                                      DocumentRepository documentRepository,
                                      ChunkRepository chunkRepository,
                                      DocumentObjectStore objectStore,
                                      DocumentChunker chunker,
                                      EmbeddingClient embeddingClient,
                                      @Value("${vhg.ingestion.topic}") String topic) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.objectStore = objectStore;
        this.chunker = chunker;
        this.embeddingClient = embeddingClient;
        this.topic = topic;
    }

    public void process(DocumentStoredEvent event) {
        TenantId tenantId = TenantId.of(event.tenantId());
        try {
            DocumentRecord document = beginProcessing(tenantId, event);
            if (document == null) {
                return;
            }

            String extractedText;
            try (InputStream original = objectStore.get(document.storageKey())) {
                extractedText = new Tika().parseToString(original);
            }
            List<String> textChunks = chunker.split(extractedText);
            if (textChunks.isEmpty()) {
                throw new IllegalStateException("Document contains no extractable text");
            }

            List<DocumentChunk> embeddedChunks = embedChunks(tenantId, document.id(), textChunks);
            boolean ready = tenantJdbcExecutor.execute(tenantId, jdbc -> persistReady(jdbc,
                    tenantId, document.id(), embeddedChunks));
            if (ready) {
                log.info("Document ingestion completed: tenantId={} documentId={} eventId={} chunkCount={} topic={}",
                        tenantId, document.id(), event.eventId(), embeddedChunks.size(), topic);
            } else {
                log.warn("Document ingestion result discarded after lifecycle changed: tenantId={} documentId={} eventId={}",
                        tenantId, document.id(), event.eventId());
            }
        } catch (Exception ex) {
            markFailed(tenantId, event.documentId());
            log.error("Document ingestion failed: tenantId={} documentId={} eventId={}",
                    tenantId, event.documentId(), event.eventId(), ex);
            throw new IllegalStateException("Document ingestion attempt failed", ex);
        }
    }

    private DocumentRecord beginProcessing(TenantId tenantId, DocumentStoredEvent event) {
        return tenantJdbcExecutor.execute(tenantId, jdbc -> {
            DocumentRecord document = documentRepository.findById(jdbc, tenantId.value(), event.documentId())
                    .orElse(null);
            if (document == null) {
                log.warn("Ingestion event references no tenant document: tenantId={} documentId={} eventId={}",
                        tenantId, event.documentId(), event.eventId());
                return null;
            }
            if (document.status() == DocumentStatus.READY
                    || document.status() == DocumentStatus.DELETE_PENDING
                    || document.status() == DocumentStatus.DELETED) {
                log.info("Ingestion event is already complete or document is deleting: tenantId={} documentId={} status={}",
                        tenantId, document.id(), document.status());
                return null;
            }
            if (document.storageKey() == null || document.storageKey().isBlank()) {
                throw new IllegalStateException("Document has no storage object key");
            }
            int changed = jdbc.update("""
                    update documents
                       set status = 'PROCESSING', failure_reason = null, updated_at = now()
                     where tenant_id = ? and id = ? and status in ('STORED', 'PROCESSING', 'FAILED')
                    """, tenantId.value(), event.documentId());
            return changed == 1 ? document : null;
        });
    }

    private List<DocumentChunk> embedChunks(TenantId tenantId, java.util.UUID documentId,
                                            List<String> textChunks) {
        List<DocumentChunk> result = new ArrayList<>(textChunks.size());
        for (int offset = 0; offset < textChunks.size(); offset += EMBEDDING_BATCH_SIZE) {
            List<String> batch = textChunks.subList(offset,
                    Math.min(offset + EMBEDDING_BATCH_SIZE, textChunks.size()));
            List<List<Double>> vectors = embeddingClient.embed(batch, tenantId.value(), documentId);
            for (int index = 0; index < batch.size(); index++) {
                int tokenCount = batch.get(index).split("\\s+").length;
                result.add(new DocumentChunk(batch.get(index), tokenCount, vectors.get(index)));
            }
        }
        return List.copyOf(result);
    }

    private boolean persistReady(JdbcOperations jdbc, TenantId tenantId,
                                 java.util.UUID documentId, List<DocumentChunk> chunks) {
        int changed = jdbc.update("""
                update documents
                   set status = 'READY', failure_reason = null, updated_at = now()
                 where tenant_id = ? and id = ? and status = 'PROCESSING'
                """, tenantId.value(), documentId);
        if (changed != 1) {
            return false;
        }
        documentRepository.deleteChunks(jdbc, tenantId.value(), documentId);
        chunkRepository.insertAll(jdbc, tenantId.value(), documentId, chunks);
        return true;
    }

    private void markFailed(TenantId tenantId, java.util.UUID documentId) {
        try {
            tenantJdbcExecutor.execute(tenantId, jdbc -> jdbc.update("""
                    update documents
                       set status = 'FAILED', failure_reason = ?, updated_at = now()
                     where tenant_id = ? and id = ? and status in ('STORED', 'PROCESSING')
                    """, FAILURE_REASON, tenantId.value(), documentId));
        } catch (RuntimeException statusFailure) {
            log.error("Could not save ingestion failure state: tenantId={} documentId={}",
                    tenantId, documentId, statusFailure);
        }
    }
}
