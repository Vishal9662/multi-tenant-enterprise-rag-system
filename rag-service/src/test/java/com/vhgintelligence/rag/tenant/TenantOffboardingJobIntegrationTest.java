package com.vhgintelligence.rag.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.persistence.TenantRepository;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Proves the purge is retryable: a storage failure leaves the tenant suspended with a scheduled
 * retry, and the next attempt purges exactly once. The scheduler is disabled so the test drives the
 * job deterministically.
 */
@SpringBootTest(properties = {
        "vhg.security.jwt.secret=vhg-offboarding-job-test-secret-0123456789",
        "vhg.security.jwt.issuer=https://issuer.test",
        "vhg.security.jwt.audience=vhg-intelligence-api",
        "vhg.tenant.offboarding.enabled=false"})
class TenantOffboardingJobIntegrationTest extends PostgresBackedTest {

    @MockitoBean
    private DocumentObjectStore objectStore;

    @MockitoBean
    private TenantIdentityCleanupClient identityCleanupClient;

    @Autowired
    private TenantOffboardingJob tenantOffboardingJob;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantJdbcExecutor tenantJdbcExecutor;

    @Test
    void retriesAfterAStorageFailureThenPurgesOnce() {
        UUID tenantId = registerTenant("purge-" + UUID.randomUUID());
        UUID documentId = UUID.randomUUID();
        String storageKey = "tenants/" + tenantId + "/documents/" + documentId + "/original";

        assertThat(tenantRepository.requestOffboarding(jdbcTemplate, tenantId, 0,
                "retention expired", "corr-job-1", "test-admin")).isEqualTo(1);
        tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            jdbc.update("""
                    insert into documents
                        (id, tenant_id, filename, content_type, size_bytes, status, storage_key)
                    values (?, ?, 'policy.txt', 'text/plain', 5, 'READY', ?)
                    """, documentId, tenantId, storageKey);
            jdbc.update("insert into document_audience_roles (tenant_id, document_id, role_name, created_at, created_by) values (?,?,'EMPLOYEE', now(), 'test')",
                    tenantId, documentId);
            jdbc.update("""
                    insert into chunks (id, tenant_id, document_id, chunk_index, content)
                    values (?, ?, ?, 0, 'chunk text')
                    """, UUID.randomUUID(), tenantId, documentId);
            jdbc.update("""
                    insert into outbox_events (id, tenant_id, document_id, event_type, payload)
                    values (?, ?, ?, 'DOCUMENT_STORED', '{}'::jsonb)
                    """, UUID.randomUUID(), tenantId, documentId);
            return null;
        });

        doThrow(new IllegalStateException("object storage down"))
                .when(objectStore).delete(storageKey);
        tenantOffboardingJob.purgeDueTenants();

        TenantRecord suspended = reload(tenantId);
        assertThat(suspended.status()).isEqualTo(TenantStatus.SUSPENDED);
        assertThat(suspended.offboardAttempts()).isEqualTo(1);
        assertThat(suspended.lastPurgeError()).contains("object storage down");
        assertThat(suspended.offboardNextAttemptAt()).isAfter(Instant.now());
        assertThat(tenantScopedCount(tenantId, "documents")).isEqualTo(1);
        verify(identityCleanupClient, never()).cleanup(any());

        reset(objectStore);
        when(identityCleanupClient.cleanup(tenantId))
                .thenReturn(new TenantIdentityCleanupClient.CleanupResult(1, 0, 0, 0, 0));
        jdbcTemplate.update("update tenants set offboard_next_attempt_at = now() where id = ?",
                tenantId);
        tenantOffboardingJob.purgeDueTenants();

        TenantRecord deleted = reload(tenantId);
        assertThat(deleted.status()).isEqualTo(TenantStatus.DELETED);
        assertThat(deleted.deletedAt()).isNotNull();
        verify(objectStore).delete(storageKey);
        verify(identityCleanupClient).cleanup(tenantId);
        assertThat(tenantScopedCount(tenantId, "documents")).isZero();
        assertThat(tenantScopedCount(tenantId, "chunks")).isZero();
        assertThat(tenantScopedCount(tenantId, "outbox_events")).isZero();
        assertThat(tenantScopedCount(tenantId, "document_audience_roles")).isZero();
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isEqualTo(1);

        tenantOffboardingJob.purgeDueTenants();
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isEqualTo(1);
    }

    @Test
    void retriesWhenAuthServiceCleanupFailsWithoutMarkingTenantDeleted() {
        UUID tenantId = registerTenant("purge-auth-" + UUID.randomUUID());
        UUID documentId = UUID.randomUUID();
        String storageKey = "tenants/" + tenantId + "/documents/" + documentId + "/original";
        assertThat(tenantRepository.requestOffboarding(jdbcTemplate, tenantId, 0,
                "contract ended", "corr-job-auth", "test-admin")).isEqualTo(1);
        tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            jdbc.update("""
                    insert into documents
                        (id, tenant_id, filename, content_type, size_bytes, status, storage_key)
                    values (?, ?, 'policy.txt', 'text/plain', 5, 'READY', ?)
                    """, documentId, tenantId, storageKey);
            return null;
        });
        when(identityCleanupClient.cleanup(tenantId))
                .thenThrow(new IllegalStateException("auth-service unavailable"));

        tenantOffboardingJob.purgeDueTenants();

        TenantRecord suspended = reload(tenantId);
        assertThat(suspended.status()).isEqualTo(TenantStatus.SUSPENDED);
        assertThat(suspended.offboardAttempts()).isEqualTo(1);
        assertThat(suspended.lastPurgeError()).contains("auth-service unavailable");
        assertThat(suspended.offboardNextAttemptAt()).isAfter(Instant.now());
        assertThat(tenantScopedCount(tenantId, "documents")).isEqualTo(1);
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isZero();

        reset(identityCleanupClient);
        when(identityCleanupClient.cleanup(tenantId))
                .thenReturn(new TenantIdentityCleanupClient.CleanupResult(2, 1, 1, 3, 1));
        jdbcTemplate.update("update tenants set offboard_next_attempt_at = now() where id = ?",
                tenantId);
        tenantOffboardingJob.purgeDueTenants();

        TenantRecord deleted = reload(tenantId);
        assertThat(deleted.status()).isEqualTo(TenantStatus.DELETED);
        verify(identityCleanupClient).cleanup(tenantId);
        assertThat(tenantScopedCount(tenantId, "documents")).isZero();
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isEqualTo(1);
    }

    private TenantRecord reload(UUID tenantId) {
        return tenantRepository.findById(jdbcTemplate, tenantId).orElseThrow();
    }

    private int tenantScopedCount(UUID tenantId, String table) {
        Integer count = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("select count(*) from " + table + " where tenant_id = ?",
                        Integer.class, tenantId));
        return count == null ? 0 : count;
    }

    private int auditCount(UUID tenantId, String action) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from tenant_audit_events where tenant_id = ? and action = ?",
                Integer.class, tenantId, action);
        return count == null ? 0 : count;
    }
}
