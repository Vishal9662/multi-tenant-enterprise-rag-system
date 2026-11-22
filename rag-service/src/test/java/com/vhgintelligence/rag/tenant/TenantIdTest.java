package com.vhgintelligence.rag.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class TenantIdTest {

    @Test
    void parsesAValidUuid() {
        UUID value = UUID.randomUUID();

        TenantId tenantId = TenantId.parse(value.toString());

        assertThat(tenantId.value()).isEqualTo(value);
        assertThat(tenantId).hasToString(value.toString());
    }

    @Test
    void trimsSurroundingWhitespace() {
        UUID value = UUID.randomUUID();

        assertThat(TenantId.parse("  " + value + "  ").value()).isEqualTo(value);
    }

    @Test
    void rejectsMissingClaim() {
        assertThatThrownBy(() -> TenantId.parse(null))
                .isInstanceOf(MissingTenantClaimException.class);
        assertThatThrownBy(() -> TenantId.parse("   "))
                .isInstanceOf(MissingTenantClaimException.class);
    }

    @Test
    void rejectsMalformedClaim() {
        assertThatThrownBy(() -> TenantId.parse("not-a-uuid"))
                .isInstanceOf(InvalidTenantIdException.class);
    }

    @Test
    void rejectsNullValueObject() {
        assertThatThrownBy(() -> new TenantId(null))
                .isInstanceOf(NullPointerException.class);
    }
}
