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
 * <p>Optional onboarding fields are provisioned in auth-service after the tenant metadata is
 * written: custom tenant roles ({@code initialRoles}) and the initial tenant administrator
 * invitation ({@code initialAdmin}). Auth-service is the single source of truth for roles,
 * memberships, and invitations (D33); the raw invitation token is emailed by auth-service and is
 * never returned by this API.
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
        @Size(max = 50) List<@Valid InitialTenantRoleRequest> initialRoles,
        @Valid InitialTenantAdminRequest initialAdmin) {
}
