package com.vhgintelligence.rag.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Initial tenant administrator invited by auth-service during onboarding. The administrator
 * always receives the built-in {@code TENANT_ADMIN} role in addition to any requested roles.
 * When {@code roleNames} is omitted the administrator receives only {@code TENANT_ADMIN}.
 */
public record InitialTenantAdminRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @Size(max = 50) List<@NotBlank @Size(max = 100) String> roleNames) {
}
