package com.vhgintelligence.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Lifecycle change request. The version is the value read from the tenant record; a mismatch means
 * another admin changed the tenant first and returns 409.
 */
public record TenantStatusChangeRequest(
        @NotNull @PositiveOrZero Integer expectedVersion,
        @NotBlank @Size(max = 500) String reason) {
}
