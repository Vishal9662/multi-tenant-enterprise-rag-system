package com.vhgintelligence.rag.tenant;

import java.util.List;
import java.util.UUID;

/**
 * Creates auth-service-owned onboarding identity for a new tenant: custom tenant roles and the
 * initial tenant administrator invitation. The implementation must be idempotent because tenant
 * create retries reuse the same tenant id.
 */
public interface TenantIdentityProvisioningClient {

    ProvisionResult provision(UUID tenantId, ProvisionRequest request);

    record ProvisionRequest(List<RoleSpec> roles, InitialAdmin initialAdmin) {
    }

    record RoleSpec(String name, String description) {
    }

    record InitialAdmin(String email, List<String> roleNames) {
    }

    record ProvisionResult(int rolesCreated, AdminResult initialAdmin) {
    }

    record AdminResult(UUID invitationId, UUID userId, String status, List<String> roles) {
    }
}
