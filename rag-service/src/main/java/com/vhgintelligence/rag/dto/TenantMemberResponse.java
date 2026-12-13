package com.vhgintelligence.rag.dto;

import com.vhgintelligence.rag.tenant.TenantMemberRecord;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TenantMemberResponse(UUID id, UUID tenantId, String issuer, String subject,
                                   String email, String displayName, String status,
                                   List<String> roles, Instant createdAt, Instant updatedAt) {
    public static TenantMemberResponse from(TenantMemberRecord record, List<String> roles) {
        return new TenantMemberResponse(record.id(), record.tenantId(), record.issuer(), record.subject(),
                record.email(), record.displayName(), record.status(), List.copyOf(roles),
                record.createdAt(), record.updatedAt());
    }
}
