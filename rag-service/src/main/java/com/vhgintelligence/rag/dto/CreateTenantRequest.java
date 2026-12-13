package com.vhgintelligence.rag.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Admin request to register a tenant. Supplying the id makes retries idempotent: the same id and
 * attributes return the existing record instead of creating a second row.
 *
 * <p>Optional bootstrap fields create the initial tenant role catalog and pre-invite the first
 * tenant admin in the same transaction as tenant creation.
 */
public record CreateTenantRequest(
        UUID tenantId,
        @NotBlank @Size(max = 200) String name,
        @NotBlank
        @Size(max = 64)
        @Pattern(regexp = "^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$",
                message = "must be lowercase letters, digits, and hyphens; it must start and end "
                        + "with a letter or digit")
        String slug,
        @Size(max = 255) String externalId,
        List<@Valid InitialTenantRoleRequest> initialRoles,
        @Valid InitialTenantAdminRequest initialAdmin) {
}
