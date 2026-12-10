package com.vhgintelligence.rag.tenant;

/** The tenant registry could not be read. Callers must fail closed. */
public class TenantRegistryUnavailableException extends RuntimeException {

    public TenantRegistryUnavailableException(Throwable cause) {
        super("Tenant registry is unavailable", cause);
    }
}
