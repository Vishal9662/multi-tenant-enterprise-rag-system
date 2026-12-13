package com.vhgintelligence.rag.worker.listener;

import com.vhgintelligence.rag.worker.dto.DocumentStoredEvent;
import com.vhgintelligence.rag.worker.service.DocumentIngestionProcessor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DocumentIngestionListener {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionListener.class);
    private final JsonMapper jsonMapper;
    private final DocumentIngestionProcessor processor;

    public DocumentIngestionListener(JsonMapper jsonMapper, DocumentIngestionProcessor processor) {
        this.jsonMapper = jsonMapper;
        this.processor = processor;
    }

    @KafkaListener(topics = "${vhg.ingestion.topic}")
    public void onMessage(String payload) {
        DocumentStoredEvent event;
        try {
            event = jsonMapper.readValue(payload, DocumentStoredEvent.class);
        } catch (JacksonException ex) {
            log.error("Invalid document ingestion event JSON; routing as permanent failure", ex);
            throw new InvalidIngestionEventException("Event payload is not valid JSON", ex);
        }
        validate(event);
        log.info("Ingestion event received: tenantId={} documentId={} eventId={} version={}",
                event.tenantId(), event.documentId(), event.eventId(), event.version());
        processor.process(event);
    }

    private void validate(DocumentStoredEvent event) {
        if (event == null) {
            throw invalid("Event body is required");
        }
        if (event.tenantId() == null) {
            throw invalid("Tenant ID is required");
        }
        if (event.documentId() == null) {
            throw invalid("Document ID is required");
        }
        if (event.eventId() == null) {
            throw invalid("Event ID is required");
        }
        if (event.version() != 1) {
            throw invalid("Unsupported ingestion event version");
        }
        if (event.eventType() == null || event.eventType().isBlank()) {
            throw invalid("Event type is required");
        }
        if (!"DOCUMENT_STORED".equals(event.eventType())) {
            throw invalid("Unsupported ingestion event type");
        }
    }

    private InvalidIngestionEventException invalid(String reason) {
        log.error("Invalid document ingestion event: reason={}", reason);
        return new InvalidIngestionEventException(reason);
    }
}
