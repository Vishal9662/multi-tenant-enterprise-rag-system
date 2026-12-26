package com.vhgintelligence.rag.tenant;

import com.vhgintelligence.rag.config.TenantOffboardingProperties;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.persistence.TenantPurgeRepository;
import com.vhgintelligence.rag.persistence.TenantRepository;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Purges tenant-owned data after an admin requests offboarding, then marks the tenant {@code DELETED}.
 *
 * <p>The tenant is already {@code SUSPENDED} by the admin request, so no request can create new
 * tenant data while the purge runs. Object deletion happens before metadata deletion because the
 * metadata is the only record of the object keys; every step is idempotent and safe to retry.
 * A failed attempt leaves the tenant suspended, records the error and schedules an exponential
 * backoff retry.
 */
@Component
public class TenantOffboardingJob {

    static final String SYSTEM_ACTOR = "system:tenant-offboarding";

    private static final Logger log = LoggerFactory.getLogger(TenantOffboardingJob.class);
    private static final int MAX_TENANTS_PER_RUN = 5;
    private static final int MAX_ERROR_LENGTH = 1000;

    private final JdbcTemplate jdbcTemplate;
    private final TenantRepository tenantRepository;
    private final TenantPurgeRepository purgeRepository;
    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final DocumentObjectStore objectStore;
    private final TenantIdentityCleanupClient identityCleanupClient;
    private final TenantOffboardingProperties properties;

    public TenantOffboardingJob(JdbcTemplate jdbcTemplate,
                                TenantRepository tenantRepository,
                                TenantPurgeRepository purgeRepository,
                                TenantJdbcExecutor tenantJdbcExecutor,
                                DocumentObjectStore objectStore,
                                TenantIdentityCleanupClient identityCleanupClient,
                                TenantOffboardingProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantRepository = tenantRepository;
        this.purgeRepository = purgeRepository;
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.objectStore = objectStore;
        this.identityCleanupClient = identityCleanupClient;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${vhg.tenant.offboarding.poll-delay:15000}")
    public void purgeDueTenants() {
        for (int processed = 0; processed < MAX_TENANTS_PER_RUN; processed++) {
            Optional<TenantRecord> claimed;
            try {
                claimed = tenantRepository.claimNextDueForPurge(jdbcTemplate,
                        OffsetDateTime.now().plus(properties.lease()));
            } catch (RuntimeException ex) {
                log.error("Could not claim a tenant for offboarding purge; retrying next poll", ex);
                return;
            }
            if (claimed.isEmpty()) {
                return;
            }
            purge(claimed.get());
        }
    }

    private void purge(TenantRecord tenant) {
        long startedAt = System.nanoTime();
        List<String> storageKeys;
        try {
            storageKeys = tenantJdbcExecutor.execute(TenantId.of(tenant.id()),
                    jdbc -> purgeRepository.findStorageKeys(jdbc, tenant.id()));
            for (String storageKey : storageKeys) {
                objectStore.delete(storageKey);
            }
        } catch (RuntimeException ex) {
            recordFailure(tenant, ex);
            return;
        }

        // Auth-service owns memberships, invitations, tenant roles and refresh tokens: purge them
        // before marking the tenant DELETED so a failure leaves the tenant SUSPENDED and retryable.
        TenantIdentityCleanupClient.CleanupResult identityCleanup;
        try {
            identityCleanup = identityCleanupClient.cleanup(tenant.id());
        } catch (RuntimeException ex) {
            recordFailure(tenant, ex);
            return;
        }

        PurgeCounts counts;
        try {
            counts = tenantJdbcExecutor.execute(TenantId.of(tenant.id()), jdbc -> {
                int documentAudienceRoles = purgeRepository.deleteDocumentAudienceRoles(jdbc, tenant.id());
                int chunks = purgeRepository.deleteChunks(jdbc, tenant.id());
                int outboxEvents = purgeRepository.deleteOutboxEvents(jdbc, tenant.id());
                int documents = purgeRepository.deleteDocuments(jdbc, tenant.id());
                if (tenantRepository.completeOffboarding(jdbc, tenant.id(), tenant.version(),
                        SYSTEM_ACTOR) != 1) {
                    throw new IllegalStateException(
                            "Tenant offboarding state changed before the purge committed");
                }
                tenantRepository.insertAudit(jdbc, new TenantAuditRecord(UUID.randomUUID(),
                        tenant.id(), SYSTEM_ACTOR, "OFFBOARD_COMPLETE",
                        TenantStatus.SUSPENDED.name(), TenantStatus.DELETED.name(),
                        tenant.offboardingReason(), tenant.offboardingCorrelationId(),
                        Instant.now()));
                return new PurgeCounts(documents, chunks, outboxEvents, storageKeys.size(), documentAudienceRoles);
            });
        } catch (RuntimeException ex) {
            recordFailure(tenant, ex);
            return;
        }

        log.info("Tenant offboarding purge completed: tenantId={} slug={} documentsPurged={} "
                        + "chunksPurged={} outboxEventsPurged={} objectsPurged={} "
                        + "documentAudienceRolesPurged={} membershipsPurged={} invitationsPurged={} "
                        + "authRolesPurged={} authAuthorizationsPurged={} authConsentsPurged={} "
                        + "attempts={} durationMs={}",
                tenant.id(), tenant.slug(), counts.documents(), counts.chunks(),
                counts.outboxEvents(), counts.objects(), counts.documentAudienceRoles(),
                identityCleanup.membershipsRemoved(), identityCleanup.invitationsRemoved(),
                identityCleanup.rolesRemoved(), identityCleanup.authorizationsRemoved(),
                identityCleanup.consentsRemoved(),
                tenant.offboardAttempts() + 1,
                (System.nanoTime() - startedAt) / 1_000_000);
    }

    private void recordFailure(TenantRecord tenant, RuntimeException failure) {
        Duration backoff = properties.backoffFor(tenant.offboardAttempts());
        OffsetDateTime nextAttemptAt = OffsetDateTime.now().plus(backoff);
        try {
            tenantRepository.markOffboardFailure(jdbcTemplate, tenant.id(), nextAttemptAt,
                    truncate(failure));
        } catch (RuntimeException persistenceFailure) {
            failure.addSuppressed(persistenceFailure);
            log.error("Could not persist offboarding purge failure state: tenantId={}",
                    tenant.id(), persistenceFailure);
        }
        log.error("Tenant offboarding purge failed; tenant stays suspended: tenantId={} "
                        + "slug={} attempt={} nextAttemptAt={} backoffMs={}",
                tenant.id(), tenant.slug(), tenant.offboardAttempts() + 1, nextAttemptAt,
                backoff.toMillis(), failure);
    }

    private static String truncate(RuntimeException failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) {
            message = failure.getClass().getSimpleName();
        }
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
    }

    private record PurgeCounts(int documents, int chunks, int outboxEvents, int objects,
                               int documentAudienceRoles) {
    }
}
