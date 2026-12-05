package com.vhgintelligence.rag.tenant;

/**
 * Tenant-scoped code ran without an established tenant. This is a programming error (a missing
 * entry-point guard), so it maps to HTTP 500 and must never fall back to a default tenant.
 */
public class MissingTenantContextException extends RuntimeException {

    public MissingTenantContextException(String message) {
        super(message);
    }
}
