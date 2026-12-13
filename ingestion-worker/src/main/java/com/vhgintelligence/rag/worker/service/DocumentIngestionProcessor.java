package com.vhgintelligence.rag.worker.service;

import com.vhgintelligence.rag.persistence.DocumentRecord;
import com.vhgintelligence.rag.persistence.DocumentRepository;
import com.vhgintelligence.rag.persistence.DocumentStatus;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.worker.config.IngestionLimitsProperties;
import com.vhgintelligence.rag.worker.config.EmbeddingProperties;
import com.vhgintelligence.rag.worker.dto.DocumentStoredEvent;
import com.vhgintelligence.rag.worker.embedding.EmbeddingClient;
import com.vhgintelligence.rag.worker.persistence.ChunkRepository;
import com.vhgintelligence.rag.worker.persistence.ChunkRepository.DocumentChunk;
import java.io.InputStream;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.tika.Tika;
import org.apache.tika.config.TikaTaskTimeout;
import org.apache.tika.exception.TikaException;
import org.apache.tika.exception.WriteLimitReachedException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Service;
import org.xml.sax.SAXException;

@Service
public class DocumentIngestionProcessor {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionProcessor.class);

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final DocumentObjectStore objectStore;
    private final DocumentChunker chunker;
    private final EmbeddingClient embeddingClient;
    private final String topic;
    private final long processingLeaseSeconds;
    private final IngestionLimitsProperties limits;
    private final EmbeddingProperties embeddingProperties;
    private final MeterRegistry meterRegistry;
    private final Counter startedCounter;
    private final Counter completedCounter;
    private final Counter failedCounter;

    public DocumentIngestionProcessor(TenantJdbcExecutor tenantJdbcExecutor,
                                      DocumentRepository documentRepository,
                                      ChunkRepository chunkRepository,
                                      DocumentObjectStore objectStore,
                                      DocumentChunker chunker,
                                      EmbeddingClient embeddingClient,
                                      @Value("${vhg.ingestion.topic}") String topic,
                                      @Value("${vhg.ingestion.processing-lease-seconds:900}") long processingLeaseSeconds,
                                      EmbeddingProperties embeddingProperties,
                                      IngestionLimitsProperties limits,
                                      MeterRegistry meterRegistry) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.objectStore = objectStore;
        this.chunker = chunker;
        this.embeddingClient = embeddingClient;
        this.topic = topic;
        this.limits = limits;
        this.embeddingProperties = embeddingProperties;
        this.meterRegistry = meterRegistry;
        this.startedCounter = Counter.builder("vhg.ingestion.documents").tag("outcome", "started").register(meterRegistry);
        this.completedCounter = Counter.builder("vhg.ingestion.documents").tag("outcome", "ready").register(meterRegistry);
        this.failedCounter = Counter.builder("vhg.ingestion.documents").tag("outcome", "failed").register(meterRegistry);
        if (processingLeaseSeconds < 1) {
            throw new IllegalArgumentException("Processing lease must be positive");
        }
        this.processingLeaseSeconds = processingLeaseSeconds;
    }

    public void process(DocumentStoredEvent event) {
        TenantId tenantId = TenantId.of(event.tenantId());
        ProcessingClaim claim = null;
        long startedAt = System.nanoTime();
        String outcome = "failed";
        int extractedCharacterCount = 0;
        startedCounter.increment();
        try {
            claim = beginProcessing(tenantId, event);
            if (claim == null) {
                outcome = "skipped";
                return;
            }
            ProcessingClaim activeClaim = claim;
            DocumentRecord document = activeClaim.document();
            log.info("Document ingestion processing started: tenantId={} documentId={} eventId={} attempt={} embeddingProvider={} embeddingModel={} embeddingVersion={} dimensions={}",
                    tenantId, document.id(), event.eventId(), activeClaim.generation(),
                    embeddingProperties.provider(), embeddingProperties.model(),
                    embeddingProperties.version(), embeddingProperties.dimensions());
            String extractedText = extractText(document);
            extractedCharacterCount = extractedText.length();
            DistributionSummary.builder("vhg.ingestion.extracted.characters")
                    .register(meterRegistry).record(extractedText.length());
            List<String> textChunks = chunker.split(extractedText, limits.maxChunksPerDocument());
            if (textChunks.isEmpty()) {
                throw new PermanentIngestionFailureException(IngestionFailureCode.DOCUMENT_NOT_READABLE,
                        "Document contains no extractable text");
            }

            if (!renewProcessingLease(tenantId, activeClaim)) {
                outcome = "skipped";
                return;
            }
            List<DocumentChunk> embeddedChunks = embedChunks(tenantId, activeClaim, textChunks);
            if (!renewProcessingLease(tenantId, activeClaim)) {
                outcome = "skipped";
                return;
            }
            boolean ready;
            try {
                ready = tenantJdbcExecutor.execute(tenantId, jdbc -> persistReady(jdbc,
                        tenantId, activeClaim, embeddedChunks));
            } catch (RuntimeException persistenceFailure) {
                throw new IngestionFailureException(IngestionFailureCode.CHUNK_PERSISTENCE_FAILED,
                        "Chunk persistence failed", persistenceFailure);
            }
            if (ready) {
                outcome = "ready";
                completedCounter.increment();
                DistributionSummary.builder("vhg.ingestion.chunks")
                        .register(meterRegistry).record(embeddedChunks.size());
                log.info("Document ingestion completed: tenantId={} documentId={} eventId={} attempt={} durationMillis={} extractedCharacters={} chunkCount={} embeddingProvider={} embeddingModel={} embeddingVersion={} topic={}",
                        tenantId, document.id(), event.eventId(), activeClaim.generation(),
                        (System.nanoTime() - startedAt) / 1_000_000, extractedText.length(),
                        embeddedChunks.size(), embeddingProperties.provider(),
                        embeddingProperties.model(), embeddingProperties.version(), topic);
            } else {
                outcome = "skipped";
                log.warn("Document ingestion result discarded after lifecycle changed: tenantId={} documentId={} eventId={}",
                        tenantId, document.id(), event.eventId());
            }
        } catch (ProcessingClaimLostException ex) {
            outcome = "skipped";
            log.info("Ingestion attempt stopped after losing its processing claim: tenantId={} documentId={} eventId={}",
                    tenantId, event.documentId(), event.eventId());
        } catch (Exception ex) {
            failedCounter.increment();
            Counter.builder("vhg.ingestion.failures").tag("failure_code", failureCode(ex))
                    .register(meterRegistry).increment();
            if (claim != null) {
                markFailed(tenantId, claim, ex, extractedCharacterCount,
                        (System.nanoTime() - startedAt) / 1_000_000);
            }
            if (ex instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Document ingestion attempt failed", ex);
        } finally {
            Timer.builder("vhg.ingestion.document.duration").tag("outcome", outcome)
                    .register(meterRegistry)
                    .record(System.nanoTime() - startedAt, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    private String extractText(DocumentRecord document) {
        if (document.sizeBytes() > limits.maxFileSizeBytes()) {
            throw new PermanentIngestionFailureException(IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                    "Document exceeds the configured file size limit");
        }
        Tika tika = new Tika();
        InputStream storedObject;
        try {
            storedObject = objectStore.get(document.storageKey());
        } catch (RuntimeException storageFailure) {
            throw new IngestionFailureException(IngestionFailureCode.INGESTION_FAILURE,
                    "Original document could not be retrieved", storageFailure);
        }
        try (InputStream source = storedObject;
             InputStream bounded = new BoundedInputStream(new BufferedInputStream(source),
                     limits.maxFileSizeBytes())) {
            String detectedType = tika.detect(bounded, document.filename()).toLowerCase(java.util.Locale.ROOT);
            if (!limits.supportedContentTypes().contains(detectedType)) {
                throw new PermanentIngestionFailureException(IngestionFailureCode.UNSUPPORTED_FORMAT,
                        "Detected document format is not supported");
            }
            Metadata metadata = new Metadata();
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, document.filename());
            int outputLimit = Math.addExact(limits.maxExtractedCharacters(), 1);
            BodyContentHandler handler = new BodyContentHandler(outputLimit);
            ParseContext context = new ParseContext();
            context.set(TikaTaskTimeout.class, new TikaTaskTimeout(limits.parserTimeoutMillis()));
            new AutoDetectParser().parse(bounded, handler, metadata, context);
            String text = handler.toString();
            if (text.length() > limits.maxExtractedCharacters()) {
                throw new PermanentIngestionFailureException(IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                        "Extracted text exceeds the configured character limit");
            }
            return text;
        } catch (IngestionFailureException ex) {
            throw ex;
        } catch (InputLimitExceededException ex) {
            throw new PermanentIngestionFailureException(IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                    "Document exceeds the configured file size limit", ex);
        } catch (IOException | TikaException | SAXException | ArithmeticException ex) {
            if (containsCause(ex, InputLimitExceededException.class)
                    || containsCause(ex, WriteLimitReachedException.class)) {
                throw new PermanentIngestionFailureException(IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                        "Document exceeds the configured file size limit", ex);
            }
            throw new PermanentIngestionFailureException(IngestionFailureCode.DOCUMENT_NOT_READABLE,
                    "Document extraction failed", ex);
        } catch (RuntimeException ex) {
            throw new PermanentIngestionFailureException(IngestionFailureCode.DOCUMENT_NOT_READABLE,
                    "Document extraction failed", ex);
        }
    }

    private boolean containsCause(Throwable failure, Class<? extends Throwable> causeType) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (causeType.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private ProcessingClaim beginProcessing(TenantId tenantId, DocumentStoredEvent event) {
        return tenantJdbcExecutor.execute(tenantId, jdbc -> {
            DocumentRecord document = documentRepository.findById(jdbc, tenantId.value(), event.documentId())
                    .orElse(null);
            if (document == null) {
                log.warn("Ingestion event acknowledged without a visible document: tenantId={} documentId={} eventId={} outcome=missing_or_other_tenant",
                        tenantId, event.documentId(), event.eventId());
                return null;
            }
            if (document.status() == DocumentStatus.READY
                    || document.status() == DocumentStatus.DELETE_PENDING
                    || document.status() == DocumentStatus.DELETED) {
                log.info("Duplicate or stale ingestion event acknowledged: tenantId={} documentId={} eventId={} status={}",
                        tenantId, document.id(), event.eventId(), document.status());
                return null;
            }
            if (document.storageKey() == null || document.storageKey().isBlank()) {
                throw new IllegalStateException("Document has no storage object key");
            }
            UUID token = UUID.randomUUID();
            List<Long> generations = jdbc.queryForList("""
                    update documents
                       set status = 'PROCESSING', failure_reason = null,
                           processing_token = ?,
                           processing_generation = processing_generation + 1,
                           processing_lease_until = now() + (? * interval '1 second'),
                           updated_at = now()
                     where tenant_id = ? and id = ?
                       and (status in ('STORED', 'FAILED')
                            or (status = 'PROCESSING' and processing_lease_until < now()))
                    returning processing_generation
                    """, Long.class,
                    token, processingLeaseSeconds, tenantId.value(), event.documentId());
            if (generations.isEmpty()) {
                log.info("Duplicate ingestion event did not acquire an active claim: tenantId={} documentId={} eventId={} status={}",
                        tenantId, document.id(), event.eventId(), document.status());
                return null;
            }
            return new ProcessingClaim(document, token, generations.getFirst());
        });
    }

    private boolean renewProcessingLease(TenantId tenantId, ProcessingClaim claim) {
        int changed = tenantJdbcExecutor.execute(tenantId, jdbc -> jdbc.update("""
                update documents
                   set processing_lease_until = now() + (? * interval '1 second'), updated_at = now()
                 where tenant_id = ? and id = ? and status = 'PROCESSING'
                   and processing_token = ? and processing_generation = ?
                """, processingLeaseSeconds, tenantId.value(), claim.document().id(),
                claim.token(), claim.generation()));
        if (changed != 1) {
            log.warn("Processing lease renewal rejected for stale attempt: tenantId={} documentId={} generation={}",
                    tenantId, claim.document().id(), claim.generation());
            return false;
        }
        Counter.builder("vhg.ingestion.lease_renewals").register(meterRegistry).increment();
        return true;
    }

    private List<DocumentChunk> embedChunks(TenantId tenantId, ProcessingClaim claim,
                                            List<String> textChunks) {
        java.util.UUID documentId = claim.document().id();
        List<DocumentChunk> result = new ArrayList<>(textChunks.size());
        int offset = 0;
        while (offset < textChunks.size()) {
            int end = offset;
            long batchCharacters = 0;
            while (end < textChunks.size() && end - offset < embeddingProperties.batchSize()) {
                int chunkCharacters = textChunks.get(end).length();
                if (chunkCharacters > embeddingProperties.maxBatchCharacters()) {
                    throw new PermanentIngestionFailureException(
                            IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                            "Chunk exceeds the configured embedding batch character limit");
                }
                if (end > offset && batchCharacters + chunkCharacters
                        > embeddingProperties.maxBatchCharacters()) {
                    break;
                }
                batchCharacters += chunkCharacters;
                end++;
            }
            List<String> batch = textChunks.subList(offset, end);
            if (!renewProcessingLease(tenantId, claim)) {
                throw new ProcessingClaimLostException();
            }
            List<List<Double>> vectors;
            try {
                vectors = embeddingClient.embed(batch, tenantId.value(), documentId);
            } catch (IngestionFailureException ex) {
                throw ex;
            } catch (RuntimeException providerFailure) {
                throw new IngestionFailureException(IngestionFailureCode.EMBEDDING_PROVIDER_ERROR,
                        "Embedding provider request failed", providerFailure);
            }
            validateVectors(vectors, batch.size());
            for (int index = 0; index < batch.size(); index++) {
                // token_count is currently informational only; this is a word-count estimate,
                // not a Voyage tokenizer count. No retrieval or billing decision uses it.
                int tokenCount = batch.get(index).split("\\s+").length;
                result.add(new DocumentChunk(batch.get(index), tokenCount, vectors.get(index)));
            }
            offset = end;
        }
        return List.copyOf(result);
    }

    private void validateVectors(List<List<Double>> vectors, int expectedCount) {
        if (vectors == null || vectors.size() != expectedCount) {
            throw new PermanentIngestionFailureException(IngestionFailureCode.INVALID_EMBEDDING_RESPONSE,
                    "Embedding response count does not match the request");
        }
        for (List<Double> vector : vectors) {
            if (vector == null || vector.size() != embeddingProperties.dimensions()
                    || vector.stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
                throw new PermanentIngestionFailureException(IngestionFailureCode.INVALID_EMBEDDING_RESPONSE,
                        "Embedding response contains an invalid vector");
            }
        }
    }

    private boolean persistReady(JdbcOperations jdbc, TenantId tenantId,
                                 ProcessingClaim claim, List<DocumentChunk> chunks) {
        UUID documentId = claim.document().id();
        List<UUID> owned = jdbc.queryForList("""
                select id from documents
                 where tenant_id = ? and id = ? and status = 'PROCESSING'
                   and processing_token = ? and processing_generation = ?
                 for update
                """, UUID.class, tenantId.value(), documentId,
                claim.token(), claim.generation());
        if (owned.isEmpty()) {
            return false;
        }
        documentRepository.deleteChunks(jdbc, tenantId.value(), documentId);
        chunkRepository.insertAll(jdbc, tenantId.value(), documentId, claim.generation(),
                embeddingProperties.provider(), embeddingProperties.model(),
                embeddingProperties.version(), embeddingProperties.dimensions(), chunks);
        int finalized = jdbc.update("""
                update documents
                   set status = 'READY', failure_reason = null, processing_token = null,
                       processing_lease_until = null, updated_at = now()
                 where tenant_id = ? and id = ? and status = 'PROCESSING'
                   and processing_token = ? and processing_generation = ?
                """, tenantId.value(), documentId, claim.token(), claim.generation());
        if (finalized != 1) {
            throw new IllegalStateException("Processing claim was lost before document finalization");
        }
        return true;
    }

    private void markFailed(TenantId tenantId, ProcessingClaim claim, Exception cause,
                            int extractedCharacterCount, long durationMillis) {
        try {
            int changed = tenantJdbcExecutor.execute(tenantId, jdbc -> jdbc.update("""
                    update documents
                       set status = 'FAILED', failure_reason = ?, processing_token = null,
                           processing_lease_until = null, updated_at = now()
                     where tenant_id = ? and id = ? and status = 'PROCESSING'
                       and processing_token = ? and processing_generation = ?
                    """, failureCode(cause), tenantId.value(), claim.document().id(),
                    claim.token(), claim.generation()));
            log.error("Document ingestion failed; source retained: tenantId={} documentId={} attempt={} durationMillis={} extractedCharacters={} failureCode={} stateUpdated={}",
                    tenantId, claim.document().id(), claim.generation(), durationMillis,
                    extractedCharacterCount, failureCode(cause), changed == 1, cause);
        } catch (RuntimeException statusFailure) {
            cause.addSuppressed(statusFailure);
            log.error("Could not save ingestion failure state: tenantId={} documentId={}",
                    tenantId, claim.document().id(), statusFailure);
        }
    }

    private String failureCode(Exception cause) {
        return cause instanceof IngestionFailureException failure
                ? failure.code().name() : IngestionFailureCode.INGESTION_FAILURE.name();
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private final long limit;
        private long count;
        private long markedCount;

        private BoundedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override
        public synchronized void mark(int readLimit) {
            super.mark(readLimit);
            markedCount = count;
        }

        @Override
        public synchronized void reset() throws IOException {
            super.reset();
            count = markedCount;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0 && ++count > limit) {
                throw new InputLimitExceededException();
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, (int) Math.min(length, limit - count + 1));
            if (read > 0 && (count += read) > limit) {
                throw new InputLimitExceededException();
            }
            return read;
        }
    }

    private static final class InputLimitExceededException extends IOException { }

    private record ProcessingClaim(DocumentRecord document, UUID token, long generation) { }

    private static final class ProcessingClaimLostException extends RuntimeException { }
}
