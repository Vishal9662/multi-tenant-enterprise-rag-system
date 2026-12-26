package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import com.vhgintelligence.auth.support.RecordingInvitationMailer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TenantManagementEndpointTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired RecordingInvitationMailer mailer;
    @Autowired ObjectMapper objectMapper;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void setUp() {
        mailer.reset();
        ensureRole("TENANT_ADMIN");
    }

    @Test
    void tenantAdminManagesRolesAndMembersWithCanonicalNames() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String adminEmail = uniqueEmail("tenant-admin");
        UUID adminId = createUser(adminEmail, "ACTIVE", true);
        addMembership(adminId, tenantId, "ACTIVE", List.of("TENANT_ADMIN"));
        String bearer = token(adminEmail, List.of());

        String analystRole = "role_" + UUID.randomUUID().toString().replace("-", "");
        String analystCanonical = analystRole.toUpperCase(java.util.Locale.ROOT);
        HttpResponse<String> created = send("POST", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer,
                json(Map.of("name", "  " + analystRole + " ", "description", " Reads documents ")));
        assertThat(created.statusCode()).isEqualTo(200);
        JsonNode role = objectMapper.readTree(created.body());
        assertThat(role.get("name").asText()).isEqualTo(analystCanonical);
        assertThat(role.get("description").asText()).isEqualTo("Reads documents");

        HttpResponse<String> duplicate = send("POST", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer,
                json(Map.of("name", analystRole)));
        assertThat(duplicate.statusCode()).isEqualTo(409);

        HttpResponse<String> blank = send("POST", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer,
                json(Map.of("name", "   ")));
        assertThat(blank.statusCode()).isEqualTo(400);

        HttpResponse<String> tooLong = send("POST", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer,
                json(Map.of("name", "r".repeat(101))));
        assertThat(tooLong.statusCode()).isEqualTo(400);

        HttpResponse<String> roles = send("GET", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer, null);
        assertThat(roles.statusCode()).isEqualTo(200);
        List<String> roleNames = new ArrayList<>();
        objectMapper.readTree(roles.body()).forEach(node -> roleNames.add(node.get("name").asText()));
        assertThat(roleNames).contains("TENANT_ADMIN", analystCanonical);

        String memberEmail = uniqueEmail("member");
        UUID memberId = createUser(memberEmail, "ACTIVE", true);
        HttpResponse<String> invited = send("POST", "/api/v1/auth/tenants/" + tenantId + "/members/invite", bearer,
                json(Map.of("email", memberEmail, "roleNames", List.of(analystRole))));
        assertThat(invited.statusCode()).isEqualTo(200);
        assertThat(invited.body()).doesNotContain("invitationUrl").doesNotContain("token=");
        JsonNode invitation = objectMapper.readTree(invited.body());
        assertThat(invitation.get("status").asText()).isEqualTo("INVITED");
        assertThat(invitation.get("roles").toString()).contains(analystCanonical);
        assertThat(mailer.sent()).hasSize(1);
        assertThat(jdbc.queryForObject("select status from tenant_memberships where tenant_id=? and user_id=?",
                String.class, tenantId, memberId)).isEqualTo("INVITED");
        assertThat(jdbc.queryForList("select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                        + "join tenant_memberships m on m.id=mr.membership_id where m.tenant_id=? and m.user_id=? "
                        + "order by r.name",
                String.class, tenantId, memberId)).containsExactly(analystCanonical);

        HttpResponse<String> activated = send("POST", "/api/v1/auth/tenants/" + tenantId + "/members/activate", bearer,
                json(Map.of("email", memberEmail)));
        assertThat(activated.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(activated.body()).get("status").asText()).isEqualTo("ACTIVE");

        String reviewerRole = "reviewer_" + UUID.randomUUID().toString().replace("-", "");
        String reviewerCanonical = reviewerRole.toUpperCase(java.util.Locale.ROOT);
        HttpResponse<String> reviewer = send("POST", "/api/v1/auth/tenants/" + tenantId + "/roles", bearer,
                json(Map.of("name", reviewerRole)));
        assertThat(reviewer.statusCode()).isEqualTo(200);

        HttpResponse<String> assigned = send("PUT",
                "/api/v1/auth/tenants/" + tenantId + "/members/" + memberId + "/roles", bearer,
                json(Map.of("roleNames", List.of(reviewerRole, analystRole))));
        assertThat(assigned.statusCode()).isEqualTo(200);
        List<String> assignedRoles = new ArrayList<>();
        objectMapper.readTree(assigned.body()).get("roles").forEach(node -> assignedRoles.add(node.asText()));
        List<String> expectedRoles = new ArrayList<>(List.of(analystCanonical, reviewerCanonical));
        expectedRoles.sort(String::compareTo);
        assertThat(assignedRoles).containsExactlyElementsOf(expectedRoles);

        HttpResponse<String> unknownAssign = send("PUT",
                "/api/v1/auth/tenants/" + tenantId + "/members/" + memberId + "/roles", bearer,
                json(Map.of("roleNames", List.of("MISSING_ROLE"))));
        assertThat(unknownAssign.statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForList("select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                        + "join tenant_memberships m on m.id=mr.membership_id where m.tenant_id=? and m.user_id=? "
                        + "order by r.name",
                String.class, tenantId, memberId)).containsExactlyElementsOf(expectedRoles);

        HttpResponse<String> members = send("GET", "/api/v1/auth/tenants/" + tenantId + "/members", bearer, null);
        assertThat(members.statusCode()).isEqualTo(200);
        assertThat(members.body()).contains(memberEmail).contains("\"ACTIVE\"").contains(reviewerCanonical);

        HttpResponse<String> disabled = send("POST",
                "/api/v1/auth/tenants/" + tenantId + "/members/" + memberId + "/disable", bearer, null);
        assertThat(disabled.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(disabled.body()).get("status").asText()).isEqualTo("DISABLED");

        HttpResponse<String> removed = send("DELETE",
                "/api/v1/auth/tenants/" + tenantId + "/members/" + memberId, bearer, null);
        assertThat(removed.statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from tenant_memberships where tenant_id=? and user_id=?",
                Integer.class, tenantId, memberId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from membership_roles mr "
                        + "join tenant_memberships m on m.id=mr.membership_id where m.tenant_id=? and m.user_id=?",
                Integer.class, tenantId, memberId)).isZero();

        String unknownRoleName = "missing_" + UUID.randomUUID().toString().replace("-", "");
        String unknownEmail = uniqueEmail("unknown-role");
        int sentBefore = mailer.sent().size();
        HttpResponse<String> unknownInvite = send("POST", "/api/v1/auth/tenants/" + tenantId + "/members/invite",
                bearer, json(Map.of("email", unknownEmail, "roleNames", List.of(unknownRoleName))));
        assertThat(unknownInvite.statusCode()).isEqualTo(400);
        assertThat(mailer.sent()).hasSize(sentBefore);
        assertThat(jdbc.queryForObject("select count(*) from roles where name=?", Integer.class,
                unknownRoleName.toUpperCase(java.util.Locale.ROOT))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from invitations where email=?", Integer.class, unknownEmail))
                .isZero();

        List<String> events = jdbc.query("select event_type from identity_audit_events where tenant_id=?",
                (rs, row) -> rs.getString("event_type"), tenantId);
        assertThat(events).contains("ROLE_CREATED", "INVITATION_CREATED", "INVITATION_EMAIL_SENT",
                "MEMBERSHIP_ACTIVATED", "MEMBERSHIP_ROLES_UPDATED", "MEMBERSHIP_DISABLED", "MEMBERSHIP_REMOVED");
        assertThat(jdbc.query("select role_id from identity_audit_events where tenant_id=? and event_type='ROLE_CREATED'",
                (rs, row) -> rs.getObject("role_id", UUID.class), tenantId)).allMatch(java.util.Objects::nonNull);
    }

    @Test
    void tenantAdminAuthorizationUsesMembershipDataAndCanonicalConstraintApplies() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        String adminEmail = uniqueEmail("admin-a");
        UUID adminId = createUser(adminEmail, "ACTIVE", true);
        addMembership(adminId, tenantA, "ACTIVE", List.of("TENANT_ADMIN"));
        String adminToken = token(adminEmail, List.of());

        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantA + "/roles", adminToken, null).statusCode())
                .isEqualTo(200);
        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantB + "/roles", adminToken, null).statusCode())
                .isEqualTo(403);

        String analystEmail = uniqueEmail("analyst");
        UUID analystId = createUser(analystEmail, "ACTIVE", true);
        String analystRole = ("analyst_" + UUID.randomUUID().toString().replace("-", ""))
                .toUpperCase(java.util.Locale.ROOT);
        addMembership(analystId, tenantA, "ACTIVE", List.of(analystRole));
        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantA + "/roles",
                token(analystEmail, List.of()), null).statusCode()).isEqualTo(403);

        String disabledEmail = uniqueEmail("disabled-admin");
        UUID disabledId = createUser(disabledEmail, "ACTIVE", true);
        addMembership(disabledId, tenantA, "DISABLED", List.of("TENANT_ADMIN"));
        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantA + "/roles",
                token(disabledEmail, List.of()), null).statusCode()).isEqualTo(403);

        String platformEmail = uniqueEmail("platform");
        UUID platformId = createUser(platformEmail, "ACTIVE", true);
        jdbc.update("insert into platform_memberships (user_id,role_id,assigned_at) values (?,'00000000-0000-0000-0000-000000000001',now())",
                platformId);
        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantA + "/roles",
                token(platformEmail, List.of("vhg-platform-admin")), null).statusCode()).isEqualTo(403);

        assertThat(send("GET", "/api/v1/auth/tenants/" + tenantA + "/roles", null, null).statusCode())
                .isEqualTo(401);

        assertThatThrownBy(() -> jdbc.update(
                "insert into roles (id,scope,name,description,created_at) values (?,'TENANT','lowercase-role','t',now())",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);

        UUID platformRoleId = UUID.randomUUID();
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'PLATFORM','MixedCasePlatformRole','t',now())",
                platformRoleId);
        assertThat(jdbc.queryForObject("select name from roles where id=?", String.class, platformRoleId))
                .isEqualTo("MixedCasePlatformRole");
    }

    @Test
    void platformAdminKeepsEquivalentAdminEndpoints() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String adminEmail = uniqueEmail("platform-admin");
        UUID adminId = createUser(adminEmail, "ACTIVE", true);
        jdbc.update("insert into platform_memberships (user_id,role_id,assigned_at) values (?,'00000000-0000-0000-0000-000000000001',now())",
                adminId);
        String adminToken = token(adminEmail, List.of("vhg-platform-admin"));

        String opsRole = "ops_" + UUID.randomUUID().toString().replace("-", "");
        String opsCanonical = opsRole.toUpperCase(java.util.Locale.ROOT);
        HttpResponse<String> role = send("POST", "/api/v1/auth/admin/tenants/" + tenantId + "/roles", adminToken,
                json(Map.of("name", opsRole, "description", "Operations")));
        assertThat(role.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(role.body()).get("name").asText()).isEqualTo(opsCanonical);

        String memberEmail = uniqueEmail("platform-member");
        UUID memberId = createUser(memberEmail, "ACTIVE", true);
        HttpResponse<String> invited = send("POST",
                "/api/v1/auth/admin/tenants/" + tenantId + "/members/invite", adminToken,
                json(Map.of("email", memberEmail, "roleNames", List.of(opsRole))));
        assertThat(invited.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(invited.body()).get("roles").toString()).contains(opsCanonical);

        HttpResponse<String> members = send("GET", "/api/v1/auth/admin/tenants/" + tenantId + "/members",
                adminToken, null);
        assertThat(members.statusCode()).isEqualTo(200);
        assertThat(members.body()).contains(memberEmail).contains("INVITED").contains(opsCanonical);

        HttpResponse<String> activated = send("POST",
                "/api/v1/auth/admin/tenants/" + tenantId + "/members/activate", adminToken,
                json(Map.of("email", memberEmail)));
        assertThat(activated.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(activated.body()).get("status").asText()).isEqualTo("ACTIVE");

        assertThat(send("PUT", "/api/v1/auth/admin/tenants/" + tenantId + "/members/" + memberId + "/roles",
                adminToken, json(Map.of("roleNames", List.of(opsRole)))).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/api/v1/auth/admin/tenants/" + tenantId + "/members/" + memberId + "/disable",
                adminToken, null).statusCode()).isEqualTo(200);
        assertThat(send("DELETE", "/api/v1/auth/admin/tenants/" + tenantId + "/members/" + memberId,
                adminToken, null).statusCode()).isEqualTo(204);

        String plainEmail = uniqueEmail("plain");
        createUser(plainEmail, "ACTIVE", true);
        assertThat(send("GET", "/api/v1/auth/admin/tenants/" + tenantId + "/roles",
                token(plainEmail, List.of()), null).statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> send(String method, String path, String bearer, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private UUID createUser(String email, String status, boolean verified) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                        + "values (?,?,?,?,?,?,now(),now())",
                id, email, "Test User", status, verified, "{noop}x");
        return id;
    }

    private void ensureRole(String name) {
        if (jdbc.query("select id from roles where scope='TENANT' and name=?",
                (rs, row) -> UUID.fromString(rs.getString("id")), name).isEmpty()) {
            jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'t',now())",
                    UUID.randomUUID(), name);
        }
    }

    private void addMembership(UUID userId, UUID tenantId, String status, List<String> roleNames) {
        UUID membershipId = UUID.randomUUID();
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) "
                        + "values (?,?,?,?,now(),now())",
                membershipId, tenantId, userId, status);
        for (String roleName : roleNames) {
            ensureRole(roleName);
            UUID roleId = jdbc.queryForObject("select id from roles where scope='TENANT' and name=?",
                    UUID.class, roleName);
            jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())",
                    membershipId, roleId);
        }
    }

    private String token(String subject, List<String> platformRoles) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("scope", List.of("vhg-api"));
        if (!platformRoles.isEmpty()) {
            claims.claim("roles", platformRoles);
        }
        return new NimbusJwtEncoder(jwkSource).encode(JwtEncoderParameters.from(claims.build())).getTokenValue();
    }
}
