package com.vhgintelligence.rag.dto;

import com.vhgintelligence.rag.tenant.TenantRecord;
import java.time.Instant;
import java.util.UUID;

public record TenantResponse(
        UUID id,
        String slug,
        String name,
        String status,
        String externalId,
        int version,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        Instant offboardingRequestedAt,
        int offboardAttempts) {

    public static TenantResponse from(TenantRecord tenant) {
        return new TenantResponse(tenant.id(), tenant.slug(), tenant.name(),
                tenant.status().name(), tenant.externalId(), tenant.version(),
                tenant.createdAt(), tenant.updatedAt(), tenant.deletedAt(),
                tenant.offboardingRequestedAt(), tenant.offboardAttempts());
    }
}
