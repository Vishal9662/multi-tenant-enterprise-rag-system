package com.vhgintelligence.rag.dto;

import com.vhgintelligence.rag.tenant.TenantAuditRecord;
import java.time.Instant;
import java.util.UUID;

public record TenantAuditResponse(
        UUID id,
        UUID tenantId,
        String actorSubject,
        String action,
        String fromStatus,
        String toStatus,
        String reason,
        String correlationId,
        Instant createdAt) {

    public static TenantAuditResponse from(TenantAuditRecord event) {
        return new TenantAuditResponse(event.id(), event.tenantId(), event.actorSubject(),
                event.action(), event.fromStatus(), event.toStatus(), event.reason(),
                event.correlationId(), event.createdAt());
    }
}
