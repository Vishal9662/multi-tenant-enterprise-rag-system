package com.vhgintelligence.rag.tenant;

/** The token names a tenant that has never been registered. */
public class UnknownTenantException extends RuntimeException {

    private final TenantId tenantId;

    public UnknownTenantException(TenantId tenantId) {
        super("Tenant is not registered");
        this.tenantId = tenantId;
    }

    public TenantId tenantId() {
        return tenantId;
    }
}
