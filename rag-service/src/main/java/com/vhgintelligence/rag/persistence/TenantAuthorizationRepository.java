package com.vhgintelligence.rag.persistence;

import com.vhgintelligence.rag.tenant.TenantMemberRecord;
import com.vhgintelligence.rag.tenant.TenantRoleRecord;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class TenantAuthorizationRepository {

    private static final RowMapper<TenantRoleRecord> ROLE_ROW_MAPPER = (rs, rowNum) -> new TenantRoleRecord(
            rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class),
            rs.getString("name"),
            rs.getString("description"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    private static final RowMapper<TenantMemberRecord> MEMBER_ROW_MAPPER = (rs, rowNum) -> new TenantMemberRecord(
            rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class),
            rs.getString("issuer"),
            rs.getString("subject"),
            rs.getString("email"),
            rs.getString("display_name"),
            rs.getString("status"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"),
            rs.getString("created_by"),
            rs.getString("updated_by"));

    public void insertRole(JdbcOperations jdbc, TenantRoleRecord role) {
        jdbc.update("""
                insert into tenant_roles (id, tenant_id, name, description, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?)
                """, role.id(), role.tenantId(), role.name(), role.description(),
                toOffsetDateTime(role.createdAt()), toOffsetDateTime(role.updatedAt()));
    }

    public List<TenantRoleRecord> listRoles(JdbcOperations jdbc) {
        return jdbc.query("""
                select id, tenant_id, name, description, created_at, updated_at
                  from tenant_roles
                 order by name, id
                """, ROLE_ROW_MAPPER);
    }

    public List<TenantRoleRecord> findRolesByNames(JdbcOperations jdbc, List<String> names) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", names.stream().map(n -> "?").toList());
        Object[] args = names.toArray();
        return jdbc.query("""
                select id, tenant_id, name, description, created_at, updated_at
                  from tenant_roles
                 where name in (%s)
                """.formatted(placeholders), ROLE_ROW_MAPPER, args);
    }

    public void insertMember(JdbcOperations jdbc, TenantMemberRecord member) {
        jdbc.update("""
                insert into tenant_members
                    (id, tenant_id, issuer, subject, email, display_name, status, created_at, updated_at, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, member.id(), member.tenantId(), member.issuer(), member.subject(),
                member.email(), member.displayName(), member.status(),
                toOffsetDateTime(member.createdAt()), toOffsetDateTime(member.updatedAt()),
                member.createdBy(), member.updatedBy());
    }

    public Optional<TenantMemberRecord> findMemberByIdentity(JdbcOperations jdbc, String issuer, String subject) {
        return jdbc.query("""
                select id, tenant_id, issuer, subject, email, display_name, status, created_at, updated_at, created_by, updated_by
                  from tenant_members
                 where issuer = ? and subject = ?
                """, MEMBER_ROW_MAPPER, issuer, subject).stream().findFirst();
    }

    public Optional<TenantMemberRecord> findMemberById(JdbcOperations jdbc, UUID memberId) {
        return jdbc.query("""
                select id, tenant_id, issuer, subject, email, display_name, status, created_at, updated_at, created_by, updated_by
                  from tenant_members
                 where id = ?
                """, MEMBER_ROW_MAPPER, memberId).stream().findFirst();
    }

    public List<TenantMemberRecord> listMembers(JdbcOperations jdbc) {
        return jdbc.query("""
                select id, tenant_id, issuer, subject, email, display_name, status, created_at, updated_at, created_by, updated_by
                  from tenant_members
                 order by created_at desc, id
                """, MEMBER_ROW_MAPPER);
    }

    public void replaceMemberRoles(JdbcOperations jdbc, UUID tenantId, UUID memberId, List<UUID> roleIds, String actor) {
        jdbc.update("delete from tenant_member_roles where member_id = ?", memberId);
        for (UUID roleId : roleIds) {
            jdbc.update("""
                    insert into tenant_member_roles (tenant_id, member_id, role_id, created_at, created_by)
                    values (?, ?, ?, now(), ?)
                    """, tenantId, memberId, roleId, actor);
        }
    }

    public List<String> findRoleNamesForMember(JdbcOperations jdbc, UUID memberId) {
        return jdbc.query("""
                select r.name
                  from tenant_member_roles mr
                  join tenant_roles r on r.id = mr.role_id and r.tenant_id = mr.tenant_id
                 where mr.member_id = ?
                 order by r.name
                """, (rs, rowNum) -> rs.getString("name"), memberId);
    }

    public List<String> findEffectiveRoleNames(JdbcOperations jdbc, String issuer, String subject) {
        return jdbc.query("""
                select r.name
                  from tenant_members m
                  join tenant_member_roles mr on mr.member_id = m.id and mr.tenant_id = m.tenant_id
                  join tenant_roles r on r.id = mr.role_id and r.tenant_id = mr.tenant_id
                 where m.issuer = ? and m.subject = ? and m.status = 'ACTIVE'
                 order by r.name
                """, (rs, rowNum) -> rs.getString("name"), issuer, subject);
    }

    public void insertDocumentAudienceRoles(JdbcOperations jdbc, UUID tenantId, UUID documentId,
                                            List<UUID> roleIds, String actor) {
        for (UUID roleId : roleIds) {
            jdbc.update("""
                    insert into document_audience_roles (tenant_id, document_id, role_id, created_at, created_by)
                    values (?, ?, ?, now(), ?)
                    on conflict do nothing
                    """, tenantId, documentId, roleId, actor);
        }
    }

    public List<UUID> findRoleIdsByNames(JdbcOperations jdbc, List<String> names) {
        return findRolesByNames(jdbc, names).stream().map(TenantRoleRecord::id).toList();
    }

    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime toOffsetDateTime(java.time.Instant value) {
        return value == null ? null : value.atOffset(java.time.ZoneOffset.UTC);
    }
}
