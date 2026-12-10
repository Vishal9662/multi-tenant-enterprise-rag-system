package com.vhgintelligence.rag.tenant;

/** The token names a registered tenant whose lifecycle state denies access. */
public class InactiveTenantException extends RuntimeException {

    private final TenantId tenantId;
    private final TenantStatus status;

    public InactiveTenantException(TenantId tenantId, TenantStatus status) {
        super("Tenant is not active");
        this.tenantId = tenantId;
        this.status = status;
    }

    public TenantId tenantId() {
        return tenantId;
    }

    public TenantStatus status() {
        return status;
    }
}
