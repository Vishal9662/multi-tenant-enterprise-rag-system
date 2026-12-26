package com.vhgintelligence.rag.tenant;

import java.util.UUID;

/**
 * Removes auth-service-owned identity state (memberships, invitations, tenant roles, refresh
 * tokens) for a tenant. Called during terminal offboarding before the tenant is marked DELETED;
 * the implementation must be idempotent so retries are safe.
 */
public interface TenantIdentityCleanupClient {

    CleanupResult cleanup(UUID tenantId);

    record CleanupResult(int membershipsRemoved, int invitationsRemoved, int rolesRemoved,
                         int authorizationsRemoved, int consentsRemoved) {
    }
}
