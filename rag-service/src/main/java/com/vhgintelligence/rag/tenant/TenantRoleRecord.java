package com.vhgintelligence.rag.tenant;

import java.time.Instant;
import java.util.UUID;

public record TenantRoleRecord(UUID id, UUID tenantId, String name, String description,
                               Instant createdAt, Instant updatedAt) {
}
