package com.vhgintelligence.rag.tenant;

import java.time.Instant;
import java.util.UUID;

/** A tenant registry row. This is global platform data, not tenant-owned content. */
public record TenantRecord(
        UUID id,
        String slug,
        String name,
        TenantStatus status,
        String externalId,
        int version,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        String createdBy,
        String updatedBy,
        Instant offboardingRequestedAt,
        String offboardingReason,
        String offboardingCorrelationId,
        int offboardAttempts,
        Instant offboardNextAttemptAt,
        String lastPurgeError) {
}
