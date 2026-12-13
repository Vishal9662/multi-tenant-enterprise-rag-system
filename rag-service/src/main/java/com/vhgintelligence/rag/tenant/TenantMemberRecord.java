package com.vhgintelligence.rag.tenant;

import java.time.Instant;
import java.util.UUID;

public record TenantMemberRecord(UUID id, UUID tenantId, String issuer, String subject,
                                 String email, String displayName, String status,
                                 Instant createdAt, Instant updatedAt,
                                 String createdBy, String updatedBy) {
}
