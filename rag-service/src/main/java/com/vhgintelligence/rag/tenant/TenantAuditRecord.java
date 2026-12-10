package com.vhgintelligence.rag.tenant;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit entry for a tenant lifecycle change. */
public record TenantAuditRecord(
        UUID id,
        UUID tenantId,
        String actorSubject,
        String action,
        String fromStatus,
        String toStatus,
        String reason,
        String correlationId,
        Instant createdAt) {
}
