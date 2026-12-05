package com.vhgintelligence.rag.tenant;

/** The access token is valid but carries no {@code tenant_id} claim. Mapped to HTTP 403. */
public class MissingTenantClaimException extends RuntimeException {

    public MissingTenantClaimException(String message) {
        super(message);
    }
}
