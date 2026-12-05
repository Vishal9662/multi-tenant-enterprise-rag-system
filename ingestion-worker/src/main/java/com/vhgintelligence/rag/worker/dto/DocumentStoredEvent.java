package com.vhgintelligence.rag.worker.dto;

import java.util.UUID;

/**
 * Versioned Kafka payload for a stored document. Shared by the listener and the
 * ingestion service.
 */
public record DocumentStoredEvent(int version, UUID eventId, UUID tenantId,
                                  UUID documentId, String eventType) {
}
