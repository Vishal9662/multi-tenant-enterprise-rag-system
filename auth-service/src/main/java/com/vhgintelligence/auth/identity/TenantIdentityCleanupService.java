package com.vhgintelligence.auth.identity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes a tenant's auth-owned identity state during terminal offboarding (D33).
 *
 * <p>Memberships and invitations are deleted (their role assignments cascade). Tenant roles created
 * for this tenant are deleted only when no other membership or invitation still references them, so
 * the global role catalog cannot be broken for other tenants. OAuth2 authorizations and consents
 * for the tenant's members are removed, which revokes their refresh tokens. The operation is
 * transactional and idempotent; audit rows are retained.
 */
@Service
public class TenantIdentityCleanupService {

    private static final Logger log = LoggerFactory.getLogger(TenantIdentityCleanupService.class);
    private final JdbcTemplate jdbc;
    private final IdentityAuditService audit;

    public TenantIdentityCleanupService(JdbcTemplate jdbc, IdentityAuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public record CleanupResponse(UUID tenantId, int membershipsRemoved, int invitationsRemoved,
                                  int rolesRemoved, int authorizationsRemoved, int consentsRemoved) {
    }

    @Transactional
    public CleanupResponse cleanup(UUID tenantId, String actor) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        Set<String> memberEmails = new LinkedHashSet<>(jdbc.query(
                "select distinct u.email from tenant_memberships m join users u on u.id = m.user_id "
                        + "where m.tenant_id = ?",
                (rs, row) -> rs.getString("email"), tenantId));

        int invitationsRemoved = jdbc.update("delete from invitations where tenant_id = ?", tenantId);
        int membershipsRemoved = jdbc.update("delete from tenant_memberships where tenant_id = ?", tenantId);

        List<UUID> createdRoleIds = jdbc.query(
                "select distinct role_id from identity_audit_events "
                        + "where tenant_id = ? and event_type = 'ROLE_CREATED' and role_id is not null",
                (rs, row) -> rs.getObject("role_id", UUID.class), tenantId);
        int rolesRemoved = 0;
        for (UUID roleId : createdRoleIds) {
            rolesRemoved += jdbc.update(
                    "delete from roles where id = ? and scope = 'TENANT' "
                            + "and id not in (select role_id from membership_roles) "
                            + "and id not in (select role_id from invitation_roles)",
                    roleId);
        }

        int authorizationsRemoved = 0;
        int consentsRemoved = 0;
        if (!memberEmails.isEmpty()) {
            String placeholders = String.join(",", memberEmails.stream().map(email -> "?").toList());
            Object[] args = new ArrayList<>(memberEmails).toArray();
            authorizationsRemoved = jdbc.update(
                    "delete from oauth2_authorization where principal_name in (" + placeholders + ")", args);
            consentsRemoved = jdbc.update(
                    "delete from oauth2_authorization_consent where principal_name in (" + placeholders + ")", args);
        }

        audit.record("TENANT_IDENTITY_CLEANUP", tenantId, null, null, null, "OFFBOARDING");
        log.info("Tenant identity cleanup completed: tenantId={} actor={} membershipsRemoved={} "
                        + "invitationsRemoved={} rolesRemoved={} authorizationsRemoved={} consentsRemoved={}",
                tenantId, actor, membershipsRemoved, invitationsRemoved, rolesRemoved,
                authorizationsRemoved, consentsRemoved);
        return new CleanupResponse(tenantId, membershipsRemoved, invitationsRemoved, rolesRemoved,
                authorizationsRemoved, consentsRemoved);
    }
}
