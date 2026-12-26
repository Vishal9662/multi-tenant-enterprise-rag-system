package com.vhgintelligence.rag.tenant;

/**
 * Failure from auth-service onboarding provisioning. {@code upstreamStatus} is the HTTP status
 * returned by auth-service, or {@code 0} when the call failed before a response was available.
 */
public class TenantIdentityProvisioningException extends RuntimeException {

    private final int upstreamStatus;

    public TenantIdentityProvisioningException(int upstreamStatus, String message) {
        super(message);
        this.upstreamStatus = upstreamStatus;
    }

    public TenantIdentityProvisioningException(int upstreamStatus, String message, Throwable cause) {
        super(message, cause);
        this.upstreamStatus = upstreamStatus;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }
}
