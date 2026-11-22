package com.vhgintelligence.rag.tenant;

/** The {@code tenant_id} claim is present but is not a UUID. Mapped to HTTP 400. */
public class InvalidTenantIdException extends RuntimeException {

    public InvalidTenantIdException(String message) {
        super(message);
    }
}
