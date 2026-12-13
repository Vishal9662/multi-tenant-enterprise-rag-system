package com.vhgintelligence.rag.persistence;

import java.time.Instant;
import java.util.UUID;

public record DocumentRecord(
        UUID id,
        UUID tenantId,
        String filename,
        String contentType,
        long sizeBytes,
        DocumentStatus status,
        String storageKey,
        String failureReason,
        String contentSha256,
        Instant createdAt,
        Instant updatedAt) {
}
