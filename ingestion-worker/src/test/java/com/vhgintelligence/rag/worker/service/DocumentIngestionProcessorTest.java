package com.vhgintelligence.rag.worker.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.vhgintelligence.rag.persistence.DocumentRecord;
import com.vhgintelligence.rag.persistence.DocumentRepository;
import com.vhgintelligence.rag.persistence.DocumentStatus;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.worker.dto.DocumentStoredEvent;
import com.vhgintelligence.rag.worker.config.IngestionLimitsProperties;
import com.vhgintelligence.rag.worker.config.EmbeddingProperties;
import com.vhgintelligence.rag.worker.embedding.EmbeddingClient;
import com.vhgintelligence.rag.worker.persistence.ChunkRepository;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class DocumentIngestionProcessorTest {

    private final TenantJdbcExecutor tenantJdbcExecutor = mock(TenantJdbcExecutor.class);
    private final DocumentRepository documentRepository = mock(DocumentRepository.class);
    private final ChunkRepository chunkRepository = mock(ChunkRepository.class);
    private final DocumentObjectStore objectStore = mock(DocumentObjectStore.class);
    private final EmbeddingClient embeddingClient = mock(EmbeddingClient.class);
    private final JdbcOperations jdbc = mock(JdbcOperations.class);
    private final UUID tenantUuid = UUID.randomUUID();
    private final UUID documentUuid = UUID.randomUUID();
    private final DocumentRecord document = new DocumentRecord(documentUuid, tenantUuid,
            "source.txt", "text/plain", 12, DocumentStatus.STORED,
            "tenants/source.txt", null, "sha", java.time.Instant.EPOCH, java.time.Instant.EPOCH);
    private final DocumentStoredEvent event = new DocumentStoredEvent(1, UUID.randomUUID(),
            tenantUuid, documentUuid, "DOCUMENT_STORED");
    private DocumentIngestionProcessor processor;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        processor = new DocumentIngestionProcessor(tenantJdbcExecutor, documentRepository,
                chunkRepository, objectStore, new DocumentChunker(2500, 250), embeddingClient,
                "document-ingestion-v1", 900,
                new EmbeddingProperties("voyage", "https://example.invalid", "test-key",
                        "voyage-4", "1", 1, "document", 16, 40000, 3, 3.0, 4, 5, 30000, 60000),
                new IngestionLimitsProperties(100, 1000, 1000, 120000, Set.of("text/plain")),
                new SimpleMeterRegistry());
        when(tenantJdbcExecutor.execute(any(TenantId.class), any()))
                .thenAnswer(invocation -> {
                    Function<JdbcOperations, Object> work = invocation.getArgument(1);
                    return work.apply(jdbc);
                });
        when(documentRepository.findById(jdbc, tenantUuid, documentUuid))
                .thenReturn(Optional.of(document));
        when(jdbc.update(contains("set processing_lease_until"), any(Object[].class)))
                .thenReturn(1);
    }

    @Test
    void activeProcessingDocumentCannotBeClaimedAgain() {
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of());

        processor.process(event);

        verify(objectStore, never()).get(anyString());
        verify(embeddingClient, never()).embed(any(), any(), any());
    }

    @Test
    void embeddingFailureMarksDocumentFailedAndPreservesOriginal() {
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of(1L));
        when(objectStore.get("tenants/source.txt"))
                .thenReturn(new ByteArrayInputStream("source text".getBytes()));
        when(embeddingClient.embed(any(), eq(tenantUuid), eq(documentUuid)))
                .thenThrow(new IllegalStateException("provider unavailable"));
        when(jdbc.update(contains("set status = 'FAILED'"), any(Object[].class))).thenReturn(1);

        org.junit.jupiter.api.Assertions.assertThrows(IngestionFailureException.class,
                () -> processor.process(event));

        verify(objectStore, never()).delete(anyString());
        verify(documentRepository, never()).deleteChunks(jdbc, tenantUuid, documentUuid);
        verify(jdbc).update(contains("set status = 'FAILED'"), any(Object[].class));
    }

    @Test
    void staleClaimCannotReplaceChunks() {
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of(2L));
        when(objectStore.get("tenants/source.txt"))
                .thenReturn(new ByteArrayInputStream("source text".getBytes()));
        when(embeddingClient.embed(any(), eq(tenantUuid), eq(documentUuid)))
                .thenReturn(List.of(List.of(0.25d)));
        when(jdbc.queryForList(contains("for update"), eq(UUID.class), any(Object[].class)))
                .thenReturn(List.of());

        processor.process(event);

        verify(documentRepository, never()).deleteChunks(jdbc, tenantUuid, documentUuid);
        verify(chunkRepository, never()).insertAll(eq(jdbc), eq(tenantUuid), eq(documentUuid),
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any());
        verify(jdbc, atLeast(3)).update(contains("set processing_lease_until"), any(Object[].class));
    }

    @Test
    void invalidEmbeddingResponseDoesNotPublishChunks() {
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of(3L));
        when(objectStore.get("tenants/source.txt"))
                .thenReturn(new ByteArrayInputStream("source text".getBytes()));
        when(embeddingClient.embed(any(), eq(tenantUuid), eq(documentUuid))).thenReturn(List.of());
        when(jdbc.update(contains("set status = 'FAILED'"), any(Object[].class))).thenReturn(1);

        org.junit.jupiter.api.Assertions.assertThrows(PermanentIngestionFailureException.class,
                () -> processor.process(event));

        verify(objectStore, never()).delete(anyString());
        verify(documentRepository, never()).deleteChunks(jdbc, tenantUuid, documentUuid);
        verify(chunkRepository, never()).insertAll(eq(jdbc), eq(tenantUuid), eq(documentUuid),
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any());
    }

    @Test
    void invalidEmbeddingDimensionDoesNotPublishChunks() {
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of(5L));
        when(objectStore.get("tenants/source.txt"))
                .thenReturn(new ByteArrayInputStream("source text".getBytes()));
        when(embeddingClient.embed(any(), eq(tenantUuid), eq(documentUuid)))
                .thenReturn(List.of(List.of(0.1d, 0.2d)));
        when(jdbc.update(contains("set status = 'FAILED'"), any(Object[].class))).thenReturn(1);

        org.junit.jupiter.api.Assertions.assertThrows(PermanentIngestionFailureException.class,
                () -> processor.process(event));

        verify(chunkRepository, never()).insertAll(eq(jdbc), eq(tenantUuid), eq(documentUuid),
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any());
    }

    @Test
    void oversizedDocumentFailsBeforeObjectRead() {
        DocumentRecord oversized = new DocumentRecord(documentUuid, tenantUuid, "source.txt",
                "text/plain", 101, DocumentStatus.STORED, "tenants/source.txt", null, "sha",
                java.time.Instant.EPOCH, java.time.Instant.EPOCH);
        when(documentRepository.findById(jdbc, tenantUuid, documentUuid))
                .thenReturn(Optional.of(oversized));
        when(jdbc.queryForList(contains("returning processing_generation"), eq(Long.class),
                any(Object[].class))).thenReturn(List.of(4L));
        when(jdbc.update(contains("set status = 'FAILED'"), any(Object[].class))).thenReturn(1);

        org.junit.jupiter.api.Assertions.assertThrows(PermanentIngestionFailureException.class,
                () -> processor.process(event));

        verify(objectStore, never()).get(anyString());
    }
}
