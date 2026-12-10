package com.vhgintelligence.rag.persistence;

import com.vhgintelligence.rag.tenant.TenantAuditRecord;
import com.vhgintelligence.rag.tenant.TenantRecord;
import com.vhgintelligence.rag.tenant.TenantStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Global tenant-registry persistence. No tenant GUC or RLS applies here: this is control-plane data
 * used to decide whether a tenant-scoped request is allowed at all.
 */
@Repository
public class TenantRepository {

    private static final RowMapper<TenantRecord> TENANT_ROW_MAPPER =
            (rs, rowNum) -> new TenantRecord(
                    rs.getObject("id", UUID.class),
                    rs.getString("slug"),
                    rs.getString("name"),
                    TenantStatus.valueOf(rs.getString("status")),
                    rs.getString("external_id"),
                    rs.getInt("version"),
                    instant(rs, "created_at"),
                    instant(rs, "updated_at"),
                    instant(rs, "deleted_at"),
                    rs.getString("created_by"),
                    rs.getString("updated_by"),
                    instant(rs, "offboarding_requested_at"),
                    rs.getString("offboarding_reason"),
                    rs.getString("offboarding_correlation_id"),
                    rs.getInt("offboard_attempts"),
                    instant(rs, "offboard_next_attempt_at"),
                    rs.getString("last_purge_error"));

    private static final RowMapper<TenantAuditRecord> AUDIT_ROW_MAPPER =
            (rs, rowNum) -> new TenantAuditRecord(
                    rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getString("actor_subject"),
                    rs.getString("action"),
                    rs.getString("from_status"),
                    rs.getString("to_status"),
                    rs.getString("reason"),
                    rs.getString("correlation_id"),
                    instant(rs, "created_at"));

    public Optional<TenantRecord> findById(JdbcOperations jdbc, UUID id) {
        return jdbc.query("""
                select id, slug, name, status, external_id, version, created_at, updated_at,
                       deleted_at, created_by, updated_by, offboarding_requested_at,
                       offboarding_reason, offboarding_correlation_id, offboard_attempts,
                       offboard_next_attempt_at, last_purge_error
                  from tenants
                 where id = ?
                """, TENANT_ROW_MAPPER, id).stream().findFirst();
    }

    public Optional<TenantRecord> findByIdForUpdate(JdbcOperations jdbc, UUID id) {
        return jdbc.query("""
                select id, slug, name, status, external_id, version, created_at, updated_at,
                       deleted_at, created_by, updated_by, offboarding_requested_at,
                       offboarding_reason, offboarding_correlation_id, offboard_attempts,
                       offboard_next_attempt_at, last_purge_error
                  from tenants
                 where id = ?
                   for update
                """, TENANT_ROW_MAPPER, id).stream().findFirst();
    }

    public Optional<TenantRecord> findBySlug(JdbcOperations jdbc, String slug) {
        return jdbc.query("""
                select id, slug, name, status, external_id, version, created_at, updated_at,
                       deleted_at, created_by, updated_by, offboarding_requested_at,
                       offboarding_reason, offboarding_correlation_id, offboard_attempts,
                       offboard_next_attempt_at, last_purge_error
                  from tenants
                 where slug = ?
                """, TENANT_ROW_MAPPER, slug).stream().findFirst();
    }

    public List<TenantRecord> findAll(JdbcOperations jdbc, int limit) {
        return jdbc.query("""
                select id, slug, name, status, external_id, version, created_at, updated_at,
                       deleted_at, created_by, updated_by, offboarding_requested_at,
                       offboarding_reason, offboarding_correlation_id, offboard_attempts,
                       offboard_next_attempt_at, last_purge_error
                  from tenants
                 order by created_at desc, id
                 limit ?
                """, TENANT_ROW_MAPPER, limit);
    }

    public void insert(JdbcOperations jdbc, TenantRecord tenant) {
        jdbc.update("""
                insert into tenants
                    (id, slug, name, status, external_id, version, created_at, updated_at,
                     deleted_at, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tenant.id(), tenant.slug(), tenant.name(), tenant.status().name(),
                tenant.externalId(), tenant.version(), toOffsetDateTime(tenant.createdAt()),
                toOffsetDateTime(tenant.updatedAt()), toOffsetDateTime(tenant.deletedAt()),
                tenant.createdBy(), tenant.updatedBy());
    }

    /**
     * Inserts unless the id or slug already exists. Returns 1 when a row was created and 0 when an
     * existing row won, which lets the service implement idempotent retries without aborting the
     * surrounding transaction with a unique-violation error.
     */
    public int insertIfAbsent(JdbcOperations jdbc, TenantRecord tenant) {
        return jdbc.update("""
                insert into tenants
                    (id, slug, name, status, external_id, version, created_at, updated_at,
                     deleted_at, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict do nothing
                """,
                tenant.id(), tenant.slug(), tenant.name(), tenant.status().name(),
                tenant.externalId(), tenant.version(), toOffsetDateTime(tenant.createdAt()),
                toOffsetDateTime(tenant.updatedAt()), toOffsetDateTime(tenant.deletedAt()),
                tenant.createdBy(), tenant.updatedBy());
    }

    /**
     * Conditional update used for optimistic locking. The version check makes concurrent admin
     * changes fail rather than silently overwrite each other.
     */
    public int updateLifecycle(JdbcOperations jdbc, UUID id, int expectedVersion,
                               TenantStatus status, OffsetDateTime deletedAt, String actor) {
        return jdbc.update("""
                update tenants
                   set status = ?, deleted_at = ?, updated_at = now(), updated_by = ?,
                       version = version + 1
                 where id = ? and version = ?
                """, status.name(), deletedAt, actor, id, expectedVersion);
    }

    /**
     * Marks the start of offboarding and suspends the tenant in one atomic step, so access stops
     * before any data is touched. The guard on {@code offboarding_requested_at} makes retries
     * idempotent and prevents a second operator from re-requesting a purge.
     */
    public int requestOffboarding(JdbcOperations jdbc, UUID id, int expectedVersion, String reason,
                                  String correlationId, String actor) {
        return jdbc.update("""
                update tenants
                   set status = 'SUSPENDED', deleted_at = null,
                       offboarding_requested_at = now(), offboarding_reason = ?,
                       offboarding_correlation_id = ?, offboard_attempts = 0,
                       offboard_next_attempt_at = now(), last_purge_error = null,
                       updated_at = now(), updated_by = ?, version = version + 1
                 where id = ? and version = ? and offboarding_requested_at is null
                """, reason, correlationId, actor, id, expectedVersion);
    }

    /**
     * Claims the next due purge by leasing it one poll interval ahead. {@code skip locked} lets
     * multiple application instances run the job without purging the same tenant twice.
     */
    public Optional<TenantRecord> claimNextDueForPurge(JdbcOperations jdbc,
                                                       OffsetDateTime leaseUntil) {
        return jdbc.query("""
                update tenants
                   set offboard_next_attempt_at = ?, updated_at = now()
                 where id = (
                     select id
                       from tenants
                      where offboarding_requested_at is not null
                        and status <> 'DELETED'
                        and coalesce(offboard_next_attempt_at, now()) <= now()
                      order by coalesce(offboard_next_attempt_at, offboarding_requested_at)
                        for update skip locked
                      limit 1)
                returning id, slug, name, status, external_id, version, created_at, updated_at,
                          deleted_at, created_by, updated_by, offboarding_requested_at,
                          offboarding_reason, offboarding_correlation_id, offboard_attempts,
                          offboard_next_attempt_at, last_purge_error
                """, TENANT_ROW_MAPPER, leaseUntil).stream().findFirst();
    }

    public int completeOffboarding(JdbcOperations jdbc, UUID id, int expectedVersion, String actor) {
        return jdbc.update("""
                update tenants
                   set status = 'DELETED', deleted_at = now(), updated_at = now(),
                       updated_by = ?, version = version + 1,
                       offboard_next_attempt_at = null, last_purge_error = null
                 where id = ? and version = ? and status <> 'DELETED'
                """, actor, id, expectedVersion);
    }

    public int markOffboardFailure(JdbcOperations jdbc, UUID id, OffsetDateTime nextAttemptAt,
                                   String error) {
        return jdbc.update("""
                update tenants
                   set offboard_attempts = offboard_attempts + 1,
                       offboard_next_attempt_at = ?, last_purge_error = ?, updated_at = now()
                 where id = ? and status <> 'DELETED'
                """, nextAttemptAt, error, id);
    }

    public void insertAudit(JdbcOperations jdbc, TenantAuditRecord event) {
        jdbc.update("""
                insert into tenant_audit_events
                    (id, tenant_id, actor_subject, action, from_status, to_status, reason,
                     correlation_id, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                event.id(), event.tenantId(), event.actorSubject(), event.action(),
                event.fromStatus(), event.toStatus(), event.reason(), event.correlationId(),
                toOffsetDateTime(event.createdAt()));
    }

    public List<TenantAuditRecord> findAudit(JdbcOperations jdbc, UUID tenantId, int limit) {
        return jdbc.query("""
                select id, tenant_id, actor_subject, action, from_status, to_status, reason,
                       correlation_id, created_at
                  from tenant_audit_events
                 where tenant_id = ?
                 order by created_at desc, id
                 limit ?
                """, AUDIT_ROW_MAPPER, tenantId, limit);
    }

    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime toOffsetDateTime(java.time.Instant value) {
        return value == null ? null : value.atOffset(java.time.ZoneOffset.UTC);
    }
}
