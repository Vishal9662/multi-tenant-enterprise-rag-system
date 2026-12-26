package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import com.vhgintelligence.auth.support.RecordingInvitationMailer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TenantProvisioningEndpointTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired RecordingInvitationMailer mailer;
    @Autowired ObjectMapper objectMapper;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void setUp() {
        mailer.reset();
    }

    @Test
    void provisionsRolesAndInitialAdminIdempotently() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String editorRole = "editor_" + suffix;
        String reviewerRole = "reviewer_" + suffix;
        String editorCanonical = editorRole.toUpperCase(Locale.ROOT);
        String reviewerCanonical = reviewerRole.toUpperCase(Locale.ROOT);
        String adminEmail = uniqueEmail("initial-admin");
        UUID adminId = createUser(adminEmail);
        String bearer = serviceToken("internal.tenant-provisioning");

        String body = provisionBody(
                List.of(Map.of("name", "  " + editorRole + " ", "description", " Edit documents "),
                        Map.of("name", reviewerRole, "description", "Review documents")),
                Map.of("email", " " + adminEmail.toUpperCase(Locale.ROOT) + " ",
                        "roleNames", List.of(editorRole)));

        HttpResponse<String> first = provision(tenantId, bearer, body);
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.body()).doesNotContain("invitationUrl").doesNotContain("token=")
                .doesNotContain("/invite?");
        JsonNode firstBody = objectMapper.readTree(first.body());
        assertThat(firstBody.path("tenantId").asText()).isEqualTo(tenantId.toString());
        assertThat(firstBody.path("rolesCreated").asInt()).isEqualTo(2);
        JsonNode admin = firstBody.path("initialAdmin");
        assertThat(admin.path("status").asText()).isEqualTo("INVITED");
        assertThat(admin.path("email").asText()).isEqualTo(adminEmail);
        assertThat(admin.path("invitationId").isTextual()).isTrue();
        assertThat(admin.path("userId").asText()).isEqualTo(adminId.toString());
        List<String> invitedRoles = new java.util.ArrayList<>();
        admin.path("roles").forEach(node -> invitedRoles.add(node.asText()));
        assertThat(invitedRoles).containsExactly(editorCanonical, "TENANT_ADMIN");

        assertThat(jdbc.queryForObject(
                "select name from roles where scope='TENANT' and upper(name)=upper(?)",
                String.class, editorRole)).isEqualTo(editorCanonical);
        assertThat(jdbc.queryForObject(
                "select description from roles where scope='TENANT' and name=?",
                String.class, editorCanonical)).isEqualTo("Edit documents");
        assertThat(jdbc.queryForList(
                "select role_id from identity_audit_events where tenant_id=? and event_type='ROLE_CREATED'",
                UUID.class, tenantId)).hasSize(2).doesNotContainNull();
        assertThat(mailer.sent()).hasSize(1);
        assertThat(mailer.sent().get(0).toEmail()).isEqualTo(adminEmail);
        assertThat(jdbc.queryForObject(
                "select status from tenant_memberships where tenant_id=? and user_id=?",
                String.class, tenantId, adminId)).isEqualTo("INVITED");
        assertThat(jdbc.queryForList(
                "select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                        + "join tenant_memberships m on m.id=mr.membership_id "
                        + "where m.tenant_id=? and m.user_id=? order by r.name",
                String.class, tenantId, adminId))
                .containsExactly(editorCanonical, "TENANT_ADMIN");

        // Retrying the same onboarding call reuses roles and reissues the pending invitation.
        HttpResponse<String> retry = provision(tenantId, bearer, body);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(retry.body()).path("rolesCreated").asInt()).isZero();
        assertThat(mailer.sent()).hasSize(2);
        assertThat(jdbc.queryForObject(
                "select count(*) from identity_audit_events where tenant_id=? and event_type='ROLE_CREATED'",
                Integer.class, tenantId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select count(*) from invitations where tenant_id=? and email=? and status='PENDING'",
                Integer.class, tenantId, adminEmail)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from invitations where tenant_id=? and email=? and status='REVOKED'",
                Integer.class, tenantId, adminEmail)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                "select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                        + "join tenant_memberships m on m.id=mr.membership_id "
                        + "where m.tenant_id=? and m.user_id=? order by r.name",
                String.class, tenantId, adminId))
                .containsExactly(editorCanonical, "TENANT_ADMIN");

        // Once the admin accepted and is ACTIVE, retrying the same request is a no-op.
        jdbc.update("update tenant_memberships set status='ACTIVE' where tenant_id=? and user_id=?",
                tenantId, adminId);
        HttpResponse<String> afterAcceptance = provision(tenantId, bearer, body);
        assertThat(afterAcceptance.statusCode()).isEqualTo(200);
        JsonNode activeAdmin = objectMapper.readTree(afterAcceptance.body()).path("initialAdmin");
        assertThat(activeAdmin.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(activeAdmin.path("invitationId").isNull()).isTrue();
        assertThat(mailer.sent()).hasSize(2);
        assertThat(jdbc.queryForObject(
                "select count(*) from invitations where tenant_id=? and email=?",
                Integer.class, tenantId, adminEmail)).isEqualTo(2);

        // An already-active admin cannot be silently granted different roles by a retry.
        HttpResponse<String> conflicting = provision(tenantId, bearer, provisionBody(
                List.of(), Map.of("email", adminEmail, "roleNames", List.of(reviewerRole))));
        assertThat(conflicting.statusCode()).isEqualTo(409);
        assertThat(mailer.sent()).hasSize(2);
        assertThat(jdbc.queryForList(
                "select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                        + "join tenant_memberships m on m.id=mr.membership_id "
                        + "where m.tenant_id=? and m.user_id=? order by r.name",
                String.class, tenantId, adminId))
                .containsExactly(editorCanonical, "TENANT_ADMIN");
    }

    @Test
    void invitesANewUserAndTheInvitationCanBeAccepted() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String email = uniqueEmail("new-admin");
        String bearer = serviceToken("internal.tenant-provisioning");

        HttpResponse<String> response = provision(tenantId, bearer,
                provisionBody(List.of(), Map.of("email", email)));
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode admin = objectMapper.readTree(response.body()).path("initialAdmin");
        assertThat(admin.path("status").asText()).isEqualTo("INVITED");
        assertThat(admin.path("userId").isNull()).isTrue();
        assertThat(admin.path("roles").toString()).contains("TENANT_ADMIN");
        assertThat(jdbc.queryForObject("select count(*) from users where email=?",
                Integer.class, email)).isZero();
        assertThat(mailer.sent()).hasSize(1);

        String url = mailer.sent().get(0).url();
        String token = url.substring(url.indexOf("token=") + "token=".length());
        String acceptBody = objectMapper.writeValueAsString(Map.of(
                "token", token, "displayName", "New Admin", "password", "correct-horse-battery"));
        HttpResponse<String> accepted = send("POST", "/api/v1/auth/invitations/accept", null, acceptBody);
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(accepted.body()).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(objectMapper.readTree(accepted.body()).path("tenantId").asText())
                .isEqualTo(tenantId.toString());
        assertThat(objectMapper.readTree(accepted.body()).path("roles").toString())
                .contains("TENANT_ADMIN");
    }

    @Test
    void rejectsAnUnknownInitialAdminRoleAndRollsBackCreatedRoles() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String roleName = ("rollback_" + UUID.randomUUID().toString().replace("-", ""))
                .toUpperCase(Locale.ROOT);
        String missingRole = "MISSING_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        String bearer = serviceToken("internal.tenant-provisioning");

        HttpResponse<String> response = provision(tenantId, bearer, provisionBody(
                List.of(Map.of("name", roleName, "description", "Should roll back")),
                Map.of("email", uniqueEmail("bad-role"), "roleNames", List.of(missingRole))));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from roles where scope='TENANT' and name=?",
                Integer.class, roleName)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from invitations where tenant_id=?",
                Integer.class, tenantId)).isZero();
        assertThat(mailer.sent()).isEmpty();

        HttpResponse<String> duplicateRole = provision(tenantId, bearer, provisionBody(
                List.of(Map.of("name", roleName), Map.of("name", roleName.toLowerCase(Locale.ROOT))),
                null));
        assertThat(duplicateRole.statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from roles where scope='TENANT' and name=?",
                Integer.class, roleName)).isZero();

        HttpResponse<String> badEmail = provision(tenantId, bearer,
                provisionBody(List.of(), Map.of("email", "not-an-email")));
        assertThat(badEmail.statusCode()).isEqualTo(400);
    }

    @Test
    void rollsBackCreatedRolesAndInvitationWhenInvitationEmailFails() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String roleName = ("mailfail_" + UUID.randomUUID().toString().replace("-", ""))
                .toUpperCase(Locale.ROOT);
        String email = uniqueEmail("mail-fail");
        String bearer = serviceToken("internal.tenant-provisioning");
        mailer.failNext();

        HttpResponse<String> response = provision(tenantId, bearer, provisionBody(
                List.of(Map.of("name", roleName, "description", "Should roll back")),
                Map.of("email", email)));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).doesNotContain("invitationUrl").doesNotContain("token=");
        assertThat(jdbc.queryForObject("select count(*) from roles where scope='TENANT' and name=?",
                Integer.class, roleName)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from identity_audit_events where tenant_id=? and event_type='ROLE_CREATED'",
                Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from invitations where tenant_id=?",
                Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from identity_audit_events where tenant_id=? and event_type='INVITATION_EMAIL_FAILED'",
                Integer.class, tenantId)).isEqualTo(1);

        // After the mailer recovers, the same idempotent request succeeds.
        mailer.reset();
        HttpResponse<String> retry = provision(tenantId, bearer, provisionBody(
                List.of(Map.of("name", roleName, "description", "Should roll back")),
                Map.of("email", email)));
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(retry.body()).path("rolesCreated").asInt()).isEqualTo(1);
        assertThat(mailer.sent()).hasSize(1);
    }

    @Test
    void provisioningRequiresTheProvisioningServiceScope() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String body = provisionBody(List.of(), null);

        assertThat(provision(tenantId, null, body).statusCode()).isEqualTo(403);
        assertThat(provision(tenantId, "not-a-jwt", body).statusCode()).isEqualTo(401);

        String cleanupToken = serviceToken("internal.tenant-cleanup");
        assertThat(provision(tenantId, cleanupToken, body).statusCode()).isEqualTo(403);

        String userEmail = uniqueEmail("plain");
        String userToken = new NimbusJwtEncoder(jwkSource).encode(JwtEncoderParameters.from(
                JwtClaimsSet.builder()
                        .issuer("http://localhost:8083")
                        .subject(userEmail)
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .claim("scope", List.of("vhg-api"))
                        .build())).getTokenValue();
        assertThat(provision(tenantId, userToken, body).statusCode()).isEqualTo(403);

        // The provisioning scope cannot call the cleanup endpoint either.
        String provisioningToken = serviceToken("internal.tenant-provisioning");
        HttpRequest cleanup = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/auth/internal/tenants/" + tenantId + "/cleanup"))
                .header("Authorization", "Bearer " + provisioningToken)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        assertThat(client.send(cleanup, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> provision(UUID tenantId, String bearer, String body) throws Exception {
        return send("POST", "/api/v1/auth/internal/tenants/" + tenantId + "/provision", bearer, body);
    }

    private HttpResponse<String> send(String method, String path, String bearer, String body)
            throws Exception {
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

    private String provisionBody(List<Map<String, Object>> roles, Map<String, Object> initialAdmin)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roles", roles);
        if (initialAdmin != null) {
            body.put("initialAdmin", initialAdmin);
        }
        return objectMapper.writeValueAsString(body);
    }

    private String serviceToken(String scope) throws Exception {
        String basic = Base64.getEncoder().encodeToString(
                "vhg-internal-service-test:test-only-service-secret".getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/oauth2/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&scope=" + scope))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body()).path("access_token").asText();
    }

    private UUID createUser(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                        + "values (?,?,?,'ACTIVE',true,'{noop}x',now(),now())",
                id, email, "Provisioning Test");
        return id;
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }
}
