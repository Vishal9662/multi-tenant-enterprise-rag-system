package com.vhgintelligence.rag.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Terminal-offboarding settings. The purge retries with exponential backoff until it succeeds or
 * the tenant is deleted; access is already blocked as soon as offboarding is requested.
 */
@ConfigurationProperties(prefix = "vhg.tenant.offboarding")
public record TenantOffboardingProperties(
        boolean enabled,
        Duration lease,
        Duration backoffInitial,
        Duration backoffMax) {

    public TenantOffboardingProperties {
        if (lease == null || lease.isNegative() || lease.isZero()) {
            lease = Duration.ofMinutes(5);
        }
        if (backoffInitial == null || backoffInitial.isNegative() || backoffInitial.isZero()) {
            backoffInitial = Duration.ofSeconds(30);
        }
        if (backoffMax == null || backoffMax.compareTo(backoffInitial) < 0) {
            backoffMax = Duration.ofHours(1);
        }
    }

    /** Doubles the initial delay per failed attempt, capped at the configured maximum. */
    public Duration backoffFor(int attempts) {
        long max = backoffMax.toMillis();
        long delay = backoffInitial.toMillis();
        for (int attempt = 0; attempt < attempts && delay < max; attempt++) {
            delay = delay > max / 2 ? max : delay * 2;
        }
        return Duration.ofMillis(Math.min(delay, max));
    }
}
