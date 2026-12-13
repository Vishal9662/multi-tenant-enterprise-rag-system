package com.vhgintelligence.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTenantRoleRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 500) String description) {
}
