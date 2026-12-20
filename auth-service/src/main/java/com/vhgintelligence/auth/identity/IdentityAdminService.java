package com.vhgintelligence.auth.identity;

import com.vhgintelligence.auth.config.InvitationProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class IdentityAdminService {

    private static final Logger log = LoggerFactory.getLogger(IdentityAdminService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$");
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final String uiBaseUrl;
    private final InvitationMailer mailer;
    private final IdentityAuditService audit;
    private final Duration invitationTtl;

    public IdentityAdminService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder,
                                InvitationProperties properties, InvitationMailer mailer,
                                IdentityAuditService audit,
                                @Value("${vhg.auth.ui-base-url:http://localhost:4200}") String uiBaseUrl) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.uiBaseUrl = uiBaseUrl.replaceAll("/+$", "");
        this.mailer = mailer;
        this.audit = audit;
        if (properties.ttl() == null || properties.ttl().isZero() || properties.ttl().isNegative()) {
            throw new IllegalStateException("vhg.auth.invitation.ttl must be positive");
        }
        this.invitationTtl = properties.ttl();
    }

    public record InviteRequest(String email, List<String> roleNames) {}
    public record ActivateRequest(String email) {}
    public record MembershipResponse(UUID membershipId, UUID tenantId, UUID userId, String email, String status, List<String> roles) {}
    // The one-time URL is emailed to the invitee; it is never returned to the API caller.
    public record InvitationResponse(UUID invitationId, UUID tenantId, UUID userId, String email,
                                     String status, List<String> roles, Instant expiresAt) {}
    public record AcceptInvitationRequest(String token, String displayName, String password) {}
    public record AcceptedInvitation(UUID membershipId, UUID tenantId, UUID userId, String email,
                                     String status, List<String> roles) {}

    @Transactional
    public InvitationResponse invite(UUID tenantId, InviteRequest request, String actorEmail) {
        String email = normalize(request.email());
        UUID actorUserId = actorEmail == null || actorEmail.isBlank() ? null
                : findOptionalUserIdByEmail(normalize(actorEmail));
        UUID userId = findOptionalUserIdByEmail(email);
        if (userId != null) {
            UUID membershipId = findMembershipId(tenantId, userId).orElseGet(UUID::randomUUID);
            int updated = jdbc.update("update tenant_memberships set status='INVITED', updated_at=now() where id=?", membershipId);
            if (updated == 0) {
                jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'INVITED',now(),now())",
                        membershipId, tenantId, userId);
            }
            jdbc.update("delete from membership_roles where membership_id=?", membershipId);
            addRolesToMembership(membershipId, request.roleNames());
        }

        List<UUID> superseded = jdbc.query(
                "select id from invitations where tenant_id=? and email=? and status='PENDING'",
                (rs, row) -> UUID.fromString(rs.getString("id")), tenantId, email);
        jdbc.update("update invitations set status='REVOKED' where tenant_id=? and email=? and status='PENDING'",
                tenantId, email);
        for (UUID invitationId : superseded) {
            audit.record("INVITATION_REVOKED", tenantId, invitationId, null, actorUserId, "SUPERSEDED");
        }

        UUID invitationId = UUID.randomUUID();
        String token = newInvitationToken();
        Instant expiresAt = Instant.now().plus(invitationTtl);
        jdbc.update("insert into invitations (id,tenant_id,email,token_hash,status,invited_by,expires_at,created_at) "
                        + "values (?,?,?,?,'PENDING',?,?,now())",
                invitationId, tenantId, email, tokenHash(token), actorUserId, Timestamp.from(expiresAt));
        for (String roleName : request.roleNames() == null ? List.<String>of() : request.roleNames()) {
            String normalized = roleName == null ? "" : roleName.trim();
            if (normalized.isEmpty()) continue;
            UUID roleId = ensureTenantRole(normalized);
            jdbc.update("insert into invitation_roles (invitation_id,role_id) values (?,?) on conflict do nothing",
                    invitationId, roleId);
        }
        audit.record("INVITATION_CREATED", tenantId, invitationId, userId, actorUserId, null);

        String invitationUrl = uiBaseUrl + "/invite?token=" + token;
        try {
            mailer.send(new InvitationMailer.InvitationMail(invitationId, tenantId, email, invitationUrl, expiresAt));
        } catch (RuntimeException exception) {
            audit.recordFailure("INVITATION_EMAIL_FAILED", tenantId, invitationId, "SMTP_ERROR");
            // Do not log the token, URL, or exception message; mail adapters echo rendered content.
            log.warn("Invitation creation rolled back after email failure: invitationId={} tenantId={} errorType={}",
                    invitationId, tenantId, exception.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invitation email delivery failed");
        }
        audit.record("INVITATION_EMAIL_SENT", tenantId, invitationId, userId, actorUserId, null);

        List<String> roles = normalizeRoles(request.roleNames());
        log.info("Created and delivered tenant invitation: invitationId={} tenantId={} userId={} roleCount={} expiresAt={}",
                invitationId, tenantId, userId, roles.size(), expiresAt);
        return new InvitationResponse(invitationId, tenantId, userId, email, "INVITED", roles, expiresAt);
    }

    @Transactional
    public AcceptedInvitation acceptInvitation(AcceptInvitationRequest request) {
        if (request == null || request.token() == null || request.token().isBlank()) {
            throw new IllegalArgumentException("Invitation token is required");
        }
        String tokenHash = tokenHash(request.token().trim());
        List<InvitationRow> invitations = jdbc.query(
                "select id,tenant_id,email,status,expires_at from invitations where token_hash=? for update",
                (rs, row) -> new InvitationRow(UUID.fromString(rs.getString("id")),
                        UUID.fromString(rs.getString("tenant_id")), rs.getString("email"),
                        rs.getString("status"), rs.getTimestamp("expires_at").toInstant()), tokenHash);
        InvitationRow invitation = invitations.stream().findFirst()
                .orElseThrow(() -> {
                    log.warn("Invitation acceptance rejected: unknown token");
                    return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Invitation is invalid or already used");
                });
        if (!"PENDING".equals(invitation.status())) {
            log.warn("Invitation acceptance rejected: invitationId={} status={}",
                    invitation.id(), invitation.status());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invitation is invalid or already used");
        }
        if (!invitation.expiresAt().isAfter(Instant.now())) {
            jdbc.update("update invitations set status='EXPIRED' where id=? and status='PENDING'", invitation.id());
            audit.record("INVITATION_EXPIRED", invitation.tenantId(), invitation.id(), null, null, "EXPIRED");
            throw new ResponseStatusException(HttpStatus.GONE, "Invitation has expired");
        }

        UUID userId = findOptionalUserIdByEmail(invitation.email());
        if (userId == null) {
            String displayName = request.displayName() == null ? "" : request.displayName().trim();
            if (displayName.isEmpty() || displayName.length() > 200) {
                throw new IllegalArgumentException("Display name is required and must be at most 200 characters");
            }
            String password = request.password();
            if (password == null || password.length() < 12 || password.length() > 128) {
                throw new IllegalArgumentException("Password must be between 12 and 128 characters");
            }
            userId = UUID.randomUUID();
            jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                            + "values (?,?,?,'ACTIVE',true,?,now(),now())",
                    userId, invitation.email(), displayName, passwordEncoder.encode(password));
        } else {
            String userStatus = jdbc.queryForObject("select status from users where id=?", String.class, userId);
            if (!"ACTIVE".equals(userStatus)) {
                log.warn("Invitation acceptance rejected: invitationId={} tenantId={} account disabled",
                        invitation.id(), invitation.tenantId());
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is disabled");
            }
        }

        UUID membershipId = findMembershipId(invitation.tenantId(), userId).orElseGet(UUID::randomUUID);
        int updated = jdbc.update("update tenant_memberships set status='ACTIVE',updated_at=now() where id=?", membershipId);
        if (updated == 0) {
            jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) "
                            + "values (?,?,?,'ACTIVE',now(),now())",
                    membershipId, invitation.tenantId(), userId);
        }
        List<String> roles = jdbc.query("select r.name from invitation_roles ir join roles r on r.id=ir.role_id "
                        + "where ir.invitation_id=? and r.scope='TENANT' order by r.name",
                (rs, row) -> rs.getString("name"), invitation.id());
        jdbc.update("delete from membership_roles where membership_id=?", membershipId);
        addRolesToMembership(membershipId, roles);
        jdbc.update("update invitations set status='ACCEPTED',accepted_at=now() "
                + "where id=? and status='PENDING'", invitation.id());
        audit.record("INVITATION_ACCEPTED", invitation.tenantId(), invitation.id(), userId, userId, null);
        log.info("Accepted tenant invitation: invitationId={} tenantId={} userId={} roleCount={}",
                invitation.id(), invitation.tenantId(), userId, roles.size());
        return new AcceptedInvitation(membershipId, invitation.tenantId(), userId, invitation.email(), "ACTIVE", roles);
    }

    @Transactional
    public MembershipResponse activate(UUID tenantId, ActivateRequest request) {
        String email = normalize(request.email());
        UUID userId = findUserIdByEmail(email);
        UUID membershipId = findMembershipId(tenantId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Membership not found"));
        jdbc.update("update tenant_memberships set status='ACTIVE', updated_at=now() where id=?", membershipId);
        log.info("Activated tenant membership: tenantId={} userId={}", tenantId, userId);
        return response(membershipId, tenantId, userId, email);
    }

    private UUID findOptionalUserIdByEmail(String email) {
        return jdbc.query("select id from users where email=?", (rs, i) -> UUID.fromString(rs.getString("id")), email)
                .stream().findFirst().orElse(null);
    }

    private UUID findUserIdByEmail(String email) {
        UUID userId = findOptionalUserIdByEmail(email);
        if (userId == null) throw new IllegalArgumentException("User not found");
        return userId;
    }

    private java.util.Optional<UUID> findMembershipId(UUID tenantId, UUID userId) {
        return jdbc.query("select id from tenant_memberships where tenant_id=? and user_id=?",
                (rs, i) -> UUID.fromString(rs.getString("id")), tenantId, userId).stream().findFirst();
    }

    private void addRolesToMembership(UUID membershipId, List<String> roleNames) {
        for (String roleName : roleNames == null ? List.<String>of() : roleNames) {
            String normalized = roleName == null ? "" : roleName.trim();
            if (normalized.isEmpty()) continue;
            UUID roleId = ensureTenantRole(normalized);
            jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now()) on conflict do nothing",
                    membershipId, roleId);
        }
    }

    private UUID ensureTenantRole(String roleName) {
        List<UUID> existing = jdbc.query("select id from roles where scope='TENANT' and name=?",
                (rs, i) -> UUID.fromString(rs.getString("id")), roleName);
        if (!existing.isEmpty()) return existing.get(0);
        UUID id = UUID.randomUUID();
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?, ?, now())",
                id, roleName, "Tenant role");
        return id;
    }

    private MembershipResponse response(UUID membershipId, UUID tenantId, UUID userId, String email) {
        String status = jdbc.queryForObject("select status from tenant_memberships where id=?", String.class, membershipId);
        List<String> roles = jdbc.query("select r.name from membership_roles mr join roles r on r.id=mr.role_id where mr.membership_id=? order by r.name",
                (rs, i) -> rs.getString("name"), membershipId);
        return new MembershipResponse(membershipId, tenantId, userId, email, status, roles);
    }

    private static String normalize(String email) {
        if (email == null || email.isBlank() || email.length() > 320 || !EMAIL.matcher(email.trim()).matches()) {
            throw new IllegalArgumentException("A valid email address is required");
        }
        return email.trim().toLowerCase();
    }

    private static List<String> normalizeRoles(List<String> values) {
        if (values == null) return List.of();
        return values.stream().filter(role -> role != null && !role.isBlank())
                .map(String::trim).distinct().toList();
    }

    private static String newInvitationToken() {
        byte[] token = new byte[32];
        RANDOM.nextBytes(token);
        return HexFormat.of().formatHex(token);
    }

    private static String tokenHash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record InvitationRow(UUID id, UUID tenantId, String email, String status, Instant expiresAt) {}
}
