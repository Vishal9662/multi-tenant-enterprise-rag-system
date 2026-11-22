package com.vhgintelligence.rag.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TenantContextTest {

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        MDC.clear();
    }

    @Test
    void requireFailsLoudlyWhenNoTenantIsSet() {
        assertThatThrownBy(TenantContext::require)
                .isInstanceOf(MissingTenantContextException.class);
    }

    @Test
    void setAndClearAreScopedToTheThread() {
        TenantId tenantId = TenantId.of(java.util.UUID.randomUUID());

        TenantContext.set(tenantId);
        assertThat(TenantContext.current()).isEqualTo(tenantId);
        assertThat(TenantContext.require()).isEqualTo(tenantId);

        TenantContext.clear();
        assertThat(TenantContext.current()).isNull();
    }
}
