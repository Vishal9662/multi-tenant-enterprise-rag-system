package com.vhgintelligence.rag.tenant;

import java.util.Objects;
import java.util.UUID;

/**
 * The identity of the tenant a request belongs to.
 *
 * <p>A {@code String} tenant identifier never crosses a service boundary: parsing happens once,
 * at the edge of the service, and invalid values are rejected there (see ADR-0003).
 */
public record TenantId(UUID value) {

    public TenantId {
        Objects.requireNonNull(value, "tenant id value must not be null");
    }

    /** Parses a raw claim value. Throws if it is absent or not a UUID. */
    public static TenantId parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new MissingTenantClaimException("Access token has no tenant_id claim");
        }
        try {
            return new TenantId(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException ex) {
            throw new InvalidTenantIdException("tenant_id claim is not a valid UUID");
        }
    }

    public static TenantId of(UUID value) {
        return new TenantId(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
