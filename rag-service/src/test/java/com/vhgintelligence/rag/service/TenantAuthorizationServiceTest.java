package com.vhgintelligence.rag.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vhgintelligence.rag.tenant.TenantId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class TenantAuthorizationServiceTest {

    private final TenantAuthorizationService service = new TenantAuthorizationService();
    private final TenantId tenantId = new TenantId(UUID.randomUUID());

    @Test
    void canonicalizesClaimRolesOnly() {
        List<String> roles = service.effectiveRoles(tenantId,
                List.of("tenant-admin", " TENANT-USER ", "tenant-admin", " "));

        assertThat(roles).containsExactly("TENANT-ADMIN", "TENANT-USER");
    }

    @Test
    void absentClaimMeansNoRoles() {
        assertThat(service.effectiveRoles(tenantId, null)).isEmpty();
    }

    @Test
    void emptyOrBlankClaimMeansNoRoles() {
        assertThat(service.effectiveRoles(tenantId, List.of())).isEmpty();
        assertThat(service.effectiveRoles(tenantId, List.of("", "   "))).isEmpty();
    }

    @Test
    void resolveGrantableRolesReturnsCanonicalHeldRoles() {
        List<String> roles = service.resolveGrantableRoles(tenantId,
                List.of("employee", "manager"), List.of(" manager ", "EMPLOYEE"));

        assertThat(roles).containsExactly("MANAGER", "EMPLOYEE");
    }

    @Test
    void resolveGrantableRolesRejectsRoleNotHeldByCaller() {
        assertThatThrownBy(() -> service.resolveGrantableRoles(tenantId,
                List.of("EMPLOYEE"), List.of("MANAGER")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Cannot grant role not held by caller")
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(403);
    }

    @Test
    void resolveGrantableRolesRejectsEverythingWhenClaimIsAbsent() {
        assertThatThrownBy(() -> service.resolveGrantableRoles(tenantId, null, List.of("EMPLOYEE")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(403);
    }

    @Test
    void resolveGrantableRolesRequiresAtLeastOneRole() {
        assertThatThrownBy(() -> service.resolveGrantableRoles(tenantId, List.of("EMPLOYEE"), List.of()))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(400);
        assertThatThrownBy(() -> service.resolveGrantableRoles(tenantId, List.of("EMPLOYEE"), List.of("  ")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(400);
    }
}
