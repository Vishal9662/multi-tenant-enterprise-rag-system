package com.vhgintelligence.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Optional custom tenant role created in auth-service during onboarding. */
public record InitialTenantRoleRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 500) String description) {
}
