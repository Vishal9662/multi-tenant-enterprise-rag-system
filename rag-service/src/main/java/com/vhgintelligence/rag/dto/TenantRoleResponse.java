package com.vhgintelligence.rag.dto;

import com.vhgintelligence.rag.tenant.TenantRoleRecord;
import java.time.Instant;
import java.util.UUID;

public record TenantRoleResponse(UUID id, UUID tenantId, String name, String description,
                                 Instant createdAt, Instant updatedAt) {
    public static TenantRoleResponse from(TenantRoleRecord record) {
        return new TenantRoleResponse(record.id(), record.tenantId(), record.name(),
                record.description(), record.createdAt(), record.updatedAt());
    }
}
