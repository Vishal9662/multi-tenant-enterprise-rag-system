package com.vhgintelligence.rag.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record BootstrapTenantAdminRequest(
        @NotNull @Valid CreateTenantRoleRequest role,
        @NotNull @Valid InviteTenantMemberRequest member) {
}
