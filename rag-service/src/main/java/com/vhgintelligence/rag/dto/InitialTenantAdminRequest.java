package com.vhgintelligence.rag.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record InitialTenantAdminRequest(
        @NotBlank @Size(max = 500) String issuer,
        @NotBlank @Size(max = 500) String subject,
        @Email @Size(max = 320) String email,
        @Size(max = 200) String displayName,
        @NotEmpty List<@NotBlank @Size(max = 100) String> roles) {
}
