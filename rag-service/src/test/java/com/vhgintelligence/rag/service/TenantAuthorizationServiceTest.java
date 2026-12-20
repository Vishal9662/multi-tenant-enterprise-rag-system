package com.vhgintelligence.rag.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.vhgintelligence.rag.persistence.TenantAuthorizationRepository;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.tenant.TenantId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.web.server.ResponseStatusException;

class TenantAuthorizationServiceTest {

    private final TenantJdbcExecutor tenantJdbc = org.mockito.Mockito.mock(TenantJdbcExecutor.class);
    private final TenantAuthorizationRepository repository = org.mockito.Mockito.mock(TenantAuthorizationRepository.class);
    private final TenantAuthorizationService service = new TenantAuthorizationService(tenantJdbc, repository);

    @Test
    void usesTenantRolesClaimWhenPresentWithoutDbLookup() {
        TenantId tenantId = new TenantId(UUID.randomUUID());
        List<String> roles = service.effectiveRoles(tenantId, "iss", "sub", List.of("tenant-admin", "tenant-user"));

        assertThat(roles).containsExactly("TENANT-ADMIN", "TENANT-USER");
        verify(tenantJdbc, never()).execute(eq(tenantId), any());
    }

    @Test
    void fallsBackToDbLookupWhenClaimMissing() {
        TenantId tenantId = new TenantId(UUID.randomUUID());
        when(tenantJdbc.execute(eq(tenantId), any())).thenAnswer(inv -> {
            Function<JdbcOperations, Object> fn = inv.getArgument(1);
            when(repository.findEffectiveRoleNames(any(), eq("iss"), eq("sub"))).thenReturn(List.of("TENANT_ADMIN"));
            return fn.apply(org.mockito.Mockito.mock(JdbcOperations.class));
        });

        List<String> roles = service.effectiveRoles(tenantId, "iss", "sub", null);

        assertThat(roles).containsExactly("TENANT_ADMIN");
        verify(tenantJdbc).execute(eq(tenantId), any());
    }

    @Test
    void emptyClaimMeansNoRoles() {
        TenantId tenantId = new TenantId(UUID.randomUUID());
        List<String> roles = service.effectiveRoles(tenantId, "iss", "sub", List.of());
        assertThat(roles).isEmpty();
        verify(tenantJdbc, never()).execute(eq(tenantId), any());
    }

    @Test
    void requireTenantAdminRejectsWhenClaimLacksRole() {
        TenantId tenantId = new TenantId(UUID.randomUUID());
        assertThatThrownBy(() -> service.requireTenantAdmin(tenantId, "iss", "sub", List.of("TENANT_USER")))
                .isInstanceOf(ResponseStatusException.class);
    }
}
