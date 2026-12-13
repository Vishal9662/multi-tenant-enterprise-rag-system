package com.vhgintelligence.rag.worker.listener;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.vhgintelligence.rag.worker.dto.DocumentStoredEvent;
import com.vhgintelligence.rag.worker.service.DocumentIngestionProcessor;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DocumentIngestionListenerTest {

    private final DocumentIngestionProcessor processor = mock(DocumentIngestionProcessor.class);
    private final DocumentIngestionListener listener = new DocumentIngestionListener(
            JsonMapper.builder().build(), processor);

    @Test
    void missingTenantIsPermanentInvalidEvent() {
        String payload = "{\"version\":1,\"eventId\":\"" + UUID.randomUUID()
                + "\",\"documentId\":\"" + UUID.randomUUID()
                + "\",\"eventType\":\"DOCUMENT_STORED\"}";

        assertThrows(InvalidIngestionEventException.class, () -> listener.onMessage(payload));

        verify(processor, never()).process(org.mockito.ArgumentMatchers.any(DocumentStoredEvent.class));
    }

    @Test
    void unsupportedVersionIsPermanentInvalidEvent() {
        String payload = "{\"version\":99,\"tenantId\":\"" + UUID.randomUUID()
                + "\",\"eventId\":\"" + UUID.randomUUID()
                + "\",\"documentId\":\"" + UUID.randomUUID()
                + "\",\"eventType\":\"DOCUMENT_STORED\"}";

        assertThrows(InvalidIngestionEventException.class, () -> listener.onMessage(payload));

        verify(processor, never()).process(org.mockito.ArgumentMatchers.any(DocumentStoredEvent.class));
    }

    @Test
    void missingEventIdIsPermanentInvalidEvent() {
        String payload = "{\"version\":1,\"tenantId\":\"" + UUID.randomUUID()
                + "\",\"documentId\":\"" + UUID.randomUUID()
                + "\",\"eventType\":\"DOCUMENT_STORED\"}";

        assertThrows(InvalidIngestionEventException.class, () -> listener.onMessage(payload));

        verify(processor, never()).process(org.mockito.ArgumentMatchers.any(DocumentStoredEvent.class));
    }

    @Test
    void validEventIsProcessed() {
        DocumentStoredEvent event = new DocumentStoredEvent(1, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "DOCUMENT_STORED");
        String payload = "{\"version\":1,\"tenantId\":\"" + event.tenantId()
                + "\",\"eventId\":\"" + event.eventId()
                + "\",\"documentId\":\"" + event.documentId()
                + "\",\"eventType\":\"DOCUMENT_STORED\"}";

        listener.onMessage(payload);

        verify(processor).process(event);
    }
}
