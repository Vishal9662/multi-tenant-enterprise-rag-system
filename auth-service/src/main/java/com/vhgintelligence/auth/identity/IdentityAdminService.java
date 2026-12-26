package com.vhgintelligence.auth.identity;

import com.vhgintelligence.auth.config.InvitationProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Identity control-plane operations. auth-service is the single source of truth for tenant roles,
 * memberships, and invitations (D33): tenant role names are canonical uppercase and are never
 * auto-created from invitation or membership input.
 */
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
    public record CreateRoleRequest(String name, String description) {}
    public record AssignRolesRequest(List<String> roleNames) {}
    public record ProvisionRole(String name, String description) {}
    public record ProvisionInitialAdmin(String email, List<String> roleNames) {}
    public record ProvisionRequest(List<ProvisionRole> roles, ProvisionInitialAdmin initialAdmin) {}
    public record ProvisionedAdmin(UUID invitationId, UUID userId, String email, String status,
                                   List<String> roles, Instant expiresAt) {}
    public record ProvisionResponse(UUID tenantId, int rolesCreated, ProvisionedAdmin initialAdmin) {}
    public record RoleResponse(UUID id, String name, String description, Instant createdAt) {}
    public record MembershipResponse(UUID membershipId, UUID tenantId, UUID userId, String email,
                                     String displayName, String status, List<String> roles) {}
    // The one-time URL is emailed to the invitee; it is never returned to the API caller.
    public record InvitationResponse(UUID invitationId, UUID tenantId, UUID userId, String email,
                                     String status, List<String> roles, Instant expiresAt) {}
    public record AcceptInvitationRequest(String token, String displayName, String password) {}
    public record AcceptedInvitation(UUID membershipId, UUID tenantId, UUID userId, String email,
                                     String status, List<String> roles) {}

    public List<RoleResponse> listRoles(UUID tenantId) {
        requireTenantId(tenantId);
        List<RoleResponse> roles = jdbc.query(
                "select id, name, description, created_at from roles where scope='TENANT' order by name",
                (rs, row) -> roleResponse(rs));
        log.debug("Listed tenant roles: tenantId={} roleCount={}", tenantId, roles.size());
        return roles;
    }

    @Transactional
    public RoleResponse createRole(UUID tenantId, CreateRoleRequest request, String actorEmail) {
        requireTenantId(tenantId);
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        String name = TenantRoleNames.canonical(request.name());
        String description = normalizeDescription(request.description());
        UUID id = UUID.randomUUID();
        try {
            if (!jdbc.query("select id from roles where scope='TENANT' and name=?",
                    (rs, row) -> rs.getObject("id", UUID.class), name).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Role already exists");
            }
            jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,?,now())",
                    id, name, description);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Role already exists");
        }
        audit.recordRole("ROLE_CREATED", tenantId, id, actorUserId(actorEmail));
        log.info("Tenant role created: tenantId={} roleId={} role={} actor={}", tenantId, id, name, actorEmail);
        return roleResponse(id);
    }

    /**
     * Internal onboarding orchestration: creates the requested tenant role catalog entries and
     * invites the initial tenant administrator. The operation runs in one transaction so a failed
     * invitation rolls back newly created roles, and it is idempotent for retries: existing roles
     * are reused, and an already-ACTIVE initial admin is left untouched when it holds the
     * requested roles. Role entries created here are audited with {@code ROLE_CREATED} so tenant
     * cleanup can remove them when no longer referenced.
     */
    @Transactional
    public ProvisionResponse provision(UUID tenantId, ProvisionRequest request, String actor) {
        requireTenantId(tenantId);
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        Map<String, String> rolesToCreate = new LinkedHashMap<>();
        if (request.roles() != null) {
            for (ProvisionRole role : request.roles()) {
                if (role == null) {
                    throw new IllegalArgumentException("Role entry is required");
                }
                String name = TenantRoleNames.canonical(role.name());
                if (rolesToCreate.containsKey(name)) {
                    throw new IllegalArgumentException("Duplicate tenant role: " + name);
                }
                rolesToCreate.put(name, normalizeDescription(role.description()));
            }
        }
        int rolesCreated = 0;
        for (Map.Entry<String, String> role : rolesToCreate.entrySet()) {
            UUID roleId = UUID.randomUUID();
            int inserted = jdbc.update(
                    "insert into roles (id,scope,name,description,created_at) "
                            + "values (?,'TENANT',?,?,now()) on conflict do nothing",
                    roleId, role.getKey(), role.getValue());
            if (inserted == 1) {
                audit.recordRole("ROLE_CREATED", tenantId, roleId, actorUserId(actor));
                rolesCreated++;
            }
        }

        ProvisionedAdmin provisionedAdmin = null;
        if (request.initialAdmin() != null) {
            provisionedAdmin = provisionInitialAdmin(tenantId, request.initialAdmin(), actor);
        }
        log.info("Provisioned tenant identity: tenantId={} rolesCreated={} initialAdminStatus={} "
                        + "invitationId={} actor={}",
                tenantId, rolesCreated,
                provisionedAdmin == null ? "NONE" : provisionedAdmin.status(),
                provisionedAdmin == null ? null : provisionedAdmin.invitationId(), actor);
        return new ProvisionResponse(tenantId, rolesCreated, provisionedAdmin);
    }

    private ProvisionedAdmin provisionInitialAdmin(UUID tenantId, ProvisionInitialAdmin initialAdmin,
                                                    String actor) {
        String email = normalize(initialAdmin.email());
        List<String> requested = initialAdmin.roleNames() == null || initialAdmin.roleNames().isEmpty()
                ? List.of(TenantRoleNames.TENANT_ADMIN)
                : TenantRoleNames.canonicalRequired(initialAdmin.roleNames());
        java.util.TreeSet<String> names = new java.util.TreeSet<>(requested);
        names.add(TenantRoleNames.TENANT_ADMIN);
        List<String> roleNames = List.copyOf(names);
        resolveTenantRoles(roleNames);

        UUID existingUserId = findOptionalUserIdByEmail(email);
        if (existingUserId != null) {
            java.util.Optional<UUID> existingMembership = findMembershipId(tenantId, existingUserId);
            if (existingMembership.isPresent()) {
                String status = jdbc.queryForObject("select status from tenant_memberships where id=?",
                        String.class, existingMembership.get());
                if ("ACTIVE".equals(status)) {
                    List<String> held = jdbc.query(
                            "select r.name from membership_roles mr join roles r on r.id = mr.role_id "
                                    + "where mr.membership_id = ? and r.scope = 'TENANT' order by r.name",
                            (rs, row) -> rs.getString("name"), existingMembership.get());
                    if (!held.containsAll(roleNames)) {
                        log.warn("Rejected tenant provisioning: initial admin already active with "
                                + "different roles: tenantId={} userId={}", tenantId, existingUserId);
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Initial admin already has an active membership with different roles");
                    }
                    return new ProvisionedAdmin(null, existingUserId, email, "ACTIVE", List.copyOf(held), null);
                }
            }
        }
        InvitationResponse invitation = invite(tenantId, new InviteRequest(email, roleNames), actor);
        return new ProvisionedAdmin(invitation.invitationId(), invitation.userId(), invitation.email(),
                invitation.status(), invitation.roles(), invitation.expiresAt());
    }

    public List<MembershipResponse> listMembers(UUID tenantId) {
        requireTenantId(tenantId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select m.id as membership_id, m.tenant_id, m.user_id, m.status, u.email, u.display_name, "
                        + "r.name as role_name from tenant_memberships m "
                        + "join users u on u.id = m.user_id "
                        + "left join membership_roles mr on mr.membership_id = m.id "
                        + "left join roles r on r.id = mr.role_id and r.scope = 'TENANT' "
                        + "where m.tenant_id = ? order by u.email, r.name", tenantId);
        Map<UUID, MembershipBuilder> byMembership = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            UUID membershipId = (UUID) row.get("membership_id");
            MembershipBuilder builder = byMembership.computeIfAbsent(membershipId, id -> new MembershipBuilder(
                    id, (UUID) row.get("tenant_id"), (UUID) row.get("user_id"),
                    (String) row.get("email"), (String) row.get("display_name"), (String) row.get("status")));
            Object role = row.get("role_name");
            if (role != null) {
                builder.roles.add(role.toString());
            }
        }
        List<MembershipResponse> result = new ArrayList<>();
        for (MembershipBuilder builder : byMembership.values()) {
            result.add(builder.build());
        }
        log.debug("Listed tenant memberships: tenantId={} memberCount={}", tenantId, result.size());
        return result;
    }

    @Transactional
    public InvitationResponse invite(UUID tenantId, InviteRequest request, String actorEmail) {
        requireTenantId(tenantId);
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        String email = normalize(request.email());
        List<String> roleNames = TenantRoleNames.canonicalRequired(request.roleNames());
        List<RoleRow> roles = resolveTenantRoles(roleNames);
        UUID actorUserId = actorUserId(actorEmail);
        UUID userId = findOptionalUserIdByEmail(email);
        if (userId != null) {
            UUID membershipId = findMembershipId(tenantId, userId).orElseGet(UUID::randomUUID);
            int updated = jdbc.update("update tenant_memberships set status='INVITED', updated_at=now() where id=?", membershipId);
            if (updated == 0) {
                jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'INVITED',now(),now())",
                        membershipId, tenantId, userId);
            }
            jdbc.update("delete from membership_roles where membership_id=?", membershipId);
            addRolesToMembership(membershipId, roles);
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
        for (RoleRow role : roles) {
            jdbc.update("insert into invitation_roles (invitation_id,role_id) values (?,?) on conflict do nothing",
                    invitationId, role.id());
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

        log.info("Created and delivered tenant invitation: invitationId={} tenantId={} userId={} roleCount={} expiresAt={}",
                invitationId, tenantId, userId, roles.size(), expiresAt);
        return new InvitationResponse(invitationId, tenantId, userId, email, "INVITED", roleNames, expiresAt);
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
        List<RoleRow> roles = jdbc.query("select r.id, r.name from invitation_roles ir join roles r on r.id=ir.role_id "
                        + "where ir.invitation_id=? and r.scope='TENANT' order by r.name",
                (rs, row) -> new RoleRow(rs.getObject("id", UUID.class), rs.getString("name")), invitation.id());
        jdbc.update("delete from membership_roles where membership_id=?", membershipId);
        addRolesToMembership(membershipId, roles);
        jdbc.update("update invitations set status='ACCEPTED',accepted_at=now() "
                + "where id=? and status='PENDING'", invitation.id());
        audit.record("INVITATION_ACCEPTED", invitation.tenantId(), invitation.id(), userId, userId, null);
        log.info("Accepted tenant invitation: invitationId={} tenantId={} userId={} roleCount={}",
                invitation.id(), invitation.tenantId(), userId, roles.size());
        return new AcceptedInvitation(membershipId, invitation.tenantId(), userId, invitation.email(), "ACTIVE",
                roles.stream().map(RoleRow::name).toList());
    }

    @Transactional
    public MembershipResponse activate(UUID tenantId, ActivateRequest request, String actorEmail) {
        requireTenantId(tenantId);
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        String email = normalize(request.email());
        UUID userId = findUserIdByEmail(email);
        UUID membershipId = requireMembershipId(tenantId, userId);
        jdbc.update("update tenant_memberships set status='ACTIVE', updated_at=now() where id=?", membershipId);
        audit.record("MEMBERSHIP_ACTIVATED", tenantId, null, userId, actorUserId(actorEmail), null);
        log.info("Activated tenant membership: tenantId={} userId={} actor={}", tenantId, userId, actorEmail);
        return membershipResponse(membershipId);
    }

    @Transactional
    public MembershipResponse assignRoles(UUID tenantId, UUID userId, AssignRolesRequest request, String actorEmail) {
        requireTenantId(tenantId);
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        UUID membershipId = requireMembershipId(tenantId, userId);
        List<String> roleNames = TenantRoleNames.canonicalAllowEmpty(request.roleNames());
        List<RoleRow> roles = resolveTenantRoles(roleNames);
        jdbc.update("delete from membership_roles where membership_id=?", membershipId);
        addRolesToMembership(membershipId, roles);
        audit.record("MEMBERSHIP_ROLES_UPDATED", tenantId, null, userId, actorUserId(actorEmail), null);
        log.info("Updated tenant membership roles: tenantId={} userId={} roleCount={} actor={}",
                tenantId, userId, roles.size(), actorEmail);
        return membershipResponse(membershipId);
    }

    @Transactional
    public MembershipResponse disable(UUID tenantId, UUID userId, String actorEmail) {
        requireTenantId(tenantId);
        UUID membershipId = requireMembershipId(tenantId, userId);
        jdbc.update("update tenant_memberships set status='DISABLED', updated_at=now() where id=?", membershipId);
        audit.record("MEMBERSHIP_DISABLED", tenantId, null, userId, actorUserId(actorEmail), null);
        log.info("Disabled tenant membership: tenantId={} userId={} actor={}", tenantId, userId, actorEmail);
        return membershipResponse(membershipId);
    }

    @Transactional
    public void remove(UUID tenantId, UUID userId, String actorEmail) {
        requireTenantId(tenantId);
        UUID membershipId = requireMembershipId(tenantId, userId);
        jdbc.update("delete from tenant_memberships where id=?", membershipId);
        audit.record("MEMBERSHIP_REMOVED", tenantId, null, userId, actorUserId(actorEmail), null);
        log.info("Removed tenant membership: tenantId={} userId={} actor={}", tenantId, userId, actorEmail);
    }

    private UUID findOptionalUserIdByEmail(String email) {
        return jdbc.query("select id from users where email=?", (rs, i) -> UUID.fromString(rs.getString("id")), email)
                .stream().findFirst().orElse(null);
    }

    private UUID findUserIdByEmail(String email) {
        UUID userId = findOptionalUserIdByEmail(email);
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        }
        return userId;
    }

    private java.util.Optional<UUID> findMembershipId(UUID tenantId, UUID userId) {
        return jdbc.query("select id from tenant_memberships where tenant_id=? and user_id=?",
                (rs, i) -> UUID.fromString(rs.getString("id")), tenantId, userId).stream().findFirst();
    }

    private UUID requireMembershipId(UUID tenantId, UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId is required");
        }
        return findMembershipId(tenantId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership not found"));
    }

    private UUID actorUserId(String actorEmail) {
        if (actorEmail == null || actorEmail.isBlank()) {
            return null;
        }
        return findOptionalUserIdByEmail(actorEmail.trim().toLowerCase(Locale.ROOT));
    }

    private void addRolesToMembership(UUID membershipId, List<RoleRow> roles) {
        for (RoleRow role : roles) {
            jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now()) on conflict do nothing",
                    membershipId, role.id());
        }
    }

    private List<RoleRow> resolveTenantRoles(List<String> roleNames) {
        if (roleNames.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", roleNames.stream().map(name -> "?").toList());
        List<RoleRow> found = jdbc.query(
                "select id, name from roles where scope='TENANT' and name in (" + placeholders + ") order by name",
                (rs, row) -> new RoleRow(rs.getObject("id", UUID.class), rs.getString("name")),
                roleNames.toArray());
        Map<String, RoleRow> byName = new LinkedHashMap<>();
        for (RoleRow role : found) {
            byName.put(role.name(), role);
        }
        List<RoleRow> result = new ArrayList<>();
        for (String name : roleNames) {
            RoleRow role = byName.get(name);
            if (role == null) {
                log.warn("Rejected unknown tenant role reference: role={}", name);
                throw new IllegalArgumentException("Unknown tenant role: " + name);
            }
            result.add(role);
        }
        return result;
    }

    private RoleResponse roleResponse(UUID roleId) {
        return jdbc.queryForObject(
                "select id, name, description, created_at from roles where id = ?",
                (rs, row) -> roleResponse(rs), roleId);
    }

    private static RoleResponse roleResponse(ResultSet rs) throws SQLException {
        return new RoleResponse(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("description"), rs.getTimestamp("created_at").toInstant());
    }

    private MembershipResponse membershipResponse(UUID membershipId) {
        MembershipRow row = jdbc.queryForObject(
                "select m.id, m.tenant_id, m.user_id, m.status, u.email, u.display_name "
                        + "from tenant_memberships m join users u on u.id = m.user_id where m.id = ?",
                (rs, i) -> new MembershipRow(rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getString("status"), rs.getString("email"), rs.getString("display_name")),
                membershipId);
        List<String> roles = jdbc.query(
                "select r.name from membership_roles mr join roles r on r.id = mr.role_id "
                        + "where mr.membership_id = ? and r.scope = 'TENANT' order by r.name",
                (rs, i) -> rs.getString("name"), membershipId);
        return new MembershipResponse(row.membershipId(), row.tenantId(), row.userId(), row.email(),
                row.displayName(), row.status(), List.copyOf(roles));
    }

    private static void requireTenantId(UUID tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
    }

    private static String normalizeDescription(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String description = value.trim();
        if (description.length() > 500) {
            throw new IllegalArgumentException("Role description must be at most 500 characters");
        }
        return description;
    }

    private static String normalize(String email) {
        if (email == null || email.isBlank() || email.length() > 320 || !EMAIL.matcher(email.trim()).matches()) {
            throw new IllegalArgumentException("A valid email address is required");
        }
        return email.trim().toLowerCase(Locale.ROOT);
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
    private record RoleRow(UUID id, String name) {}
    private record MembershipRow(UUID membershipId, UUID tenantId, UUID userId, String status,
                                 String email, String displayName) {}

    private static final class MembershipBuilder {
        final UUID membershipId;
        final UUID tenantId;
        final UUID userId;
        final String email;
        final String displayName;
        final String status;
        final List<String> roles = new ArrayList<>();

        MembershipBuilder(UUID membershipId, UUID tenantId, UUID userId, String email,
                          String displayName, String status) {
            this.membershipId = membershipId;
            this.tenantId = tenantId;
            this.userId = userId;
            this.email = email;
            this.displayName = displayName;
            this.status = status;
        }

        MembershipResponse build() {
            return new MembershipResponse(membershipId, tenantId, userId, email, displayName, status,
                    List.copyOf(roles));
        }
    }
}
