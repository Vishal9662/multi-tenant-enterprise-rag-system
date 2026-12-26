package com.vhgintelligence.auth.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class IdentityRepository {

    private static final Logger log = LoggerFactory.getLogger(IdentityRepository.class);
    private final JdbcTemplate jdbc;

    public IdentityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserIdentity> findByEmail(String email) {
        List<UserIdentity> rows = jdbc.query(
                "select id, email, display_name, status, email_verified from users where email = ?",
                (rs, i) -> mapUser(rs), normalize(email));
        return rows.stream().findFirst();
    }

    public List<String> findPlatformRoles(UUID userId) {
        return jdbc.query(
                "select r.name from platform_memberships pm join roles r on r.id = pm.role_id "
                        + "where pm.user_id = ? and r.scope = 'PLATFORM' order by r.name",
                (rs, i) -> rs.getString("name"), userId);
    }

    public Optional<MembershipView> findMembership(UUID userId, UUID tenantId) {
        return findMemberships(userId).stream()
                .filter(membership -> tenantId.equals(membership.tenantId()))
                .findFirst();
    }

    public List<MembershipView> findMemberships(UUID userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select m.id as membership_id, m.tenant_id, m.status, r.name as role_name "
                        + "from tenant_memberships m "
                        + "left join membership_roles mr on mr.membership_id = m.id "
                        + "left join roles r on r.id = mr.role_id and r.scope = 'TENANT' "
                        + "where m.user_id = ? order by m.tenant_id, r.name", userId);
        Map<UUID, MembershipViewBuilder> byMembership = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            UUID membershipId = (UUID) row.get("membership_id");
            MembershipViewBuilder builder = byMembership.computeIfAbsent(membershipId,
                    id -> new MembershipViewBuilder(id, (UUID) row.get("tenant_id"), (String) row.get("status")));
            Object role = row.get("role_name");
            if (role != null) {
                builder.roles.add(role.toString());
            }
        }
        List<MembershipView> result = new ArrayList<>();
        for (MembershipViewBuilder b : byMembership.values()) {
            result.add(new MembershipView(b.membershipId, b.tenantId, b.status, List.copyOf(b.roles)));
        }
        log.debug("Loaded memberships for userId={}: count={}", userId, result.size());
        return result;
    }

    public Optional<UUID> findSelectedTenantId(UUID userId) {
        List<UUID> rows = jdbc.query("select selected_tenant_id from users where id = ?",
                (rs, i) -> rs.getObject("selected_tenant_id", UUID.class), userId);
        return rows.stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public void updateSelectedTenant(UUID userId, UUID tenantId) {
        int updated = jdbc.update(
                "update users set selected_tenant_id = ?, updated_at = now() where id = ?",
                tenantId, userId);
        if (updated != 1) {
            throw new IllegalStateException("User not found while updating tenant selection: " + userId);
        }
    }

    private static UserIdentity mapUser(ResultSet rs) throws SQLException {
        return new UserIdentity(UUID.fromString(rs.getString("id")), rs.getString("email"),
                rs.getString("display_name"), rs.getString("status"), rs.getBoolean("email_verified"));
    }

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private static final class MembershipViewBuilder {
        final UUID membershipId;
        final UUID tenantId;
        final String status;
        final List<String> roles = new ArrayList<>();

        MembershipViewBuilder(UUID membershipId, UUID tenantId, String status) {
            this.membershipId = membershipId;
            this.tenantId = tenantId;
            this.status = status;
        }
    }
}
