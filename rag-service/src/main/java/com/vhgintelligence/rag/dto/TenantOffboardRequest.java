package com.vhgintelligence.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Request to start permanent offboarding. The typed slug prevents the wrong tenant from being
 * destroyed by a copy/pasted id; the version prevents acting on stale admin state.
 */
public record TenantOffboardRequest(
        @NotNull @PositiveOrZero Integer expectedVersion,
        @NotBlank @Size(max = 64) String confirmSlug,
        @NotBlank @Size(max = 500) String reason) {
}
