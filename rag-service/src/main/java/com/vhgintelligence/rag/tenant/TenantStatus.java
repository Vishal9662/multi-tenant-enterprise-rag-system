package com.vhgintelligence.rag.tenant;

/** Lifecycle state of a registered tenant. */
public enum TenantStatus {
    ACTIVE,
    SUSPENDED,
    DELETED;

    public boolean allowsRequests() {
        return this == ACTIVE;
    }
}
