package com.vhgintelligence.rag.tenant;

/**
 * Request-scoped holder for the authenticated tenant.
 *
 * <p>This is plumbing, not an API: business code receives a {@link TenantId} as a method
 * parameter. The value is always established by {@link TenantContextFilter} and cleared in a
 * {@code finally} block so it cannot leak to the next request on a pooled thread (ADR-0003).
 */
public final class TenantContext {

    /** MDC key used by every log line emitted while handling a tenant-scoped request. */
    public static final String MDC_KEY = "tenantId";

    private static final ThreadLocal<TenantId> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(TenantId tenantId) {
        CURRENT.set(tenantId);
    }

    /** The current tenant, or {@code null} when the request is not tenant-scoped. */
    public static TenantId current() {
        return CURRENT.get();
    }

    /**
     * The current tenant, failing loudly when absent.
     *
     * <p>A missing tenant here is a programming error, never a reason to fall back to a default
     * tenant. It surfaces as HTTP 500 so the defect is visible instead of silently scoping data.
     */
    public static TenantId require() {
        TenantId tenantId = CURRENT.get();
        if (tenantId == null) {
            throw new MissingTenantContextException(
                    "No tenant in context: the request is not tenant-scoped");
        }
        return tenantId;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
