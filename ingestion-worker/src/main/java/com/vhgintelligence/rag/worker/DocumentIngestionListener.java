package com.vhgintelligence.rag.worker;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import java.util.UUID;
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

    @KafkaListener(topics = "${vhg.embedding.topic}")
    public void onMessage(String payload) {
        try {
            DocumentStoredEvent event = jsonMapper.readValue(payload, DocumentStoredEvent.class);
            if (event.version() != 1 || !"DOCUMENT_STORED".equals(event.eventType())) {
                throw new IllegalArgumentException("Unsupported ingestion event version or type");
            }
            log.info("Ingestion event received: tenantId={} documentId={} eventId={} version={}",
                    event.tenantId(), event.documentId(), event.eventId(), event.version());
            processor.process(event);
        } catch (JacksonException | IllegalArgumentException ex) {
            log.error("Invalid document ingestion event; record cannot be processed", ex);
            throw ex;
        }
    }

    public record DocumentStoredEvent(int version, UUID eventId, UUID tenantId,
                                      UUID documentId, String eventType) {
    }
}
