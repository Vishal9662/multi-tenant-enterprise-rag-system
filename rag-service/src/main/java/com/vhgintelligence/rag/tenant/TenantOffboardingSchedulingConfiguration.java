package com.vhgintelligence.rag.tenant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables the offboarding purge schedule independently of the ingestion outbox schedule, so a
 * deployment can run either, both, or neither. Purge is on by default because skipping it would
 * leave suspended tenant data behind indefinitely.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "vhg.tenant.offboarding.enabled", havingValue = "true",
        matchIfMissing = true)
class TenantOffboardingSchedulingConfiguration {
}
