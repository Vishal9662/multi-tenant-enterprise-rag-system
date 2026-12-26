package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TenantCleanupEndpointTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired ObjectMapper objectMapper;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void serviceClientCleanupRemovesTenantIdentityStateAndIsIdempotent() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID otherTenantId = UUID.randomUUID();
        UUID tenantRole = UUID.randomUUID();
        UUID sharedRole = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        String memberEmail = uniqueEmail("member");
        String outsiderEmail = uniqueEmail("outsider");
        String invitedEmail = uniqueEmail("invited");
        String tenantRoleName = "CLEANUP_" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        String sharedRoleName = "SHARED_" + UUID.randomUUID().toString().replace("-", "").toUpperCase();

        createUser(memberId, memberEmail);
        createUser(outsiderId, outsiderEmail);
        createRole(tenantRole, tenantRoleName);
        createRole(sharedRole, sharedRoleName);
        auditRoleCreated(tenantId, tenantRole);
        auditRoleCreated(tenantId, sharedRole);

        addMembership(memberId, tenantId, "ACTIVE", List.of(tenantRoleName, sharedRoleName));
        addMembership(outsiderId, otherTenantId, "ACTIVE", List.of(sharedRoleName));
        jdbc.update("insert into invitations (id,tenant_id,email,token_hash,status,expires_at,created_at) "
                        + "values (?,?,?,?,'PENDING',now() + interval '1' day,now())",
                UUID.randomUUID(), tenantId, invitedEmail, "hash-" + UUID.randomUUID());
        jdbc.update("insert into invitations (id,tenant_id,email,token_hash,status,expires_at,created_at) "
                        + "values (?,?,?,?,'PENDING',now() + interval '1' day,now())",
                UUID.randomUUID(), otherTenantId, uniqueEmail("other-invited"), "hash-" + UUID.randomUUID());
        insertAuthorization("auth-" + UUID.randomUUID(), memberEmail);
        insertAuthorization("auth-" + UUID.randomUUID(), outsiderEmail);
        insertConsent("vhg-ui-test", memberEmail);
        insertConsent("vhg-ui-test", outsiderEmail);

        String serviceToken = serviceToken();
        HttpResponse<String> cleaned = cleanup(tenantId, serviceToken);
        assertThat(cleaned.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(cleaned.body());
        assertThat(body.path("tenantId").asText()).isEqualTo(tenantId.toString());
        assertThat(body.path("membershipsRemoved").asInt()).isEqualTo(1);
        assertThat(body.path("invitationsRemoved").asInt()).isEqualTo(1);
        assertThat(body.path("rolesRemoved").asInt()).isEqualTo(1);
        assertThat(body.path("authorizationsRemoved").asInt()).isEqualTo(1);
        assertThat(body.path("consentsRemoved").asInt()).isEqualTo(1);

        assertThat(count("tenant_memberships", "tenant_id", tenantId)).isZero();
        assertThat(count("invitations", "tenant_id", tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from roles where id=?", Integer.class, tenantRole)).isZero();
        // A role another tenant still uses must remain in the global catalog.
        assertThat(jdbc.queryForObject("select count(*) from roles where id=?", Integer.class, sharedRole))
                .isEqualTo(1);
        assertThat(count("oauth2_authorization", "principal_name", memberEmail)).isZero();
        assertThat(count("oauth2_authorization_consent", "principal_name", memberEmail)).isZero();
        // Other tenants, users, and their sessions are untouched.
        assertThat(count("tenant_memberships", "tenant_id", otherTenantId)).isEqualTo(1);
        assertThat(count("invitations", "tenant_id", otherTenantId)).isEqualTo(1);
        assertThat(count("oauth2_authorization", "principal_name", outsiderEmail)).isEqualTo(1);
        assertThat(count("oauth2_authorization_consent", "principal_name", outsiderEmail)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                "select event_type from identity_audit_events where tenant_id=? order by created_at",
                String.class, tenantId)).contains("TENANT_IDENTITY_CLEANUP");

        HttpResponse<String> retry = cleanup(tenantId, serviceToken);
        assertThat(retry.statusCode()).isEqualTo(200);
        JsonNode retryBody = objectMapper.readTree(retry.body());
        assertThat(retryBody.path("membershipsRemoved").asInt()).isZero();
        assertThat(retryBody.path("invitationsRemoved").asInt()).isZero();
        assertThat(retryBody.path("rolesRemoved").asInt()).isZero();
        assertThat(retryBody.path("authorizationsRemoved").asInt()).isZero();
        assertThat(retryBody.path("consentsRemoved").asInt()).isZero();
    }

    @Test
    void cleanupRequiresInternalServiceScope() throws Exception {
        UUID tenantId = UUID.randomUUID();
        // A cookie-style write without CSRF is rejected before authorization.
        assertThat(cleanup(tenantId, null).statusCode()).isEqualTo(403);
        // An invalid Bearer token is rejected by the resource server as 401.
        assertThat(cleanup(tenantId, "not-a-jwt").statusCode()).isEqualTo(401);

        String userEmail = uniqueEmail("plain");
        createUser(UUID.randomUUID(), userEmail);
        String userToken = NimbusJwtEncoder.class.cast(new NimbusJwtEncoder(jwkSource)).encode(
                JwtEncoderParameters.from(JwtClaimsSet.builder()
                        .issuer("http://localhost:8083")
                        .subject(userEmail)
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .claim("scope", List.of("vhg-api"))
                        .build())).getTokenValue();
        assertThat(cleanup(tenantId, userToken).statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> cleanup(UUID tenantId, String bearer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/auth/internal/tenants/" + tenantId + "/cleanup"));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        builder.POST(HttpRequest.BodyPublishers.noBody());
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String serviceToken() throws Exception {
        String basic = Base64.getEncoder().encodeToString(
                "vhg-internal-service-test:test-only-service-secret".getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/oauth2/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "grant_type=client_credentials&scope=internal.tenant-cleanup"))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body()).path("access_token").asText();
    }

    private void createUser(UUID id, String email) {
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                        + "values (?,?,?,'ACTIVE',true,'{noop}x',now(),now())",
                id, email, "Cleanup Test");
    }

    private void createRole(UUID id, String name) {
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,null,now())",
                id, name);
    }

    private void auditRoleCreated(UUID tenantId, UUID roleId) {
        jdbc.update("insert into identity_audit_events (id,event_type,tenant_id,role_id,created_at) "
                        + "values (?,'ROLE_CREATED',?,?,now())",
                UUID.randomUUID(), tenantId, roleId);
    }

    private void addMembership(UUID userId, UUID tenantId, String status, List<String> roleNames) {
        UUID membershipId = UUID.randomUUID();
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) "
                        + "values (?,?,?,?,now(),now())",
                membershipId, tenantId, userId, status);
        for (String roleName : roleNames) {
            UUID roleId = jdbc.queryForObject("select id from roles where scope='TENANT' and name=?",
                    UUID.class, roleName);
            jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())",
                    membershipId, roleId);
        }
    }

    private void insertAuthorization(String id, String principal) {
        jdbc.update("insert into oauth2_authorization "
                        + "(id,registered_client_id,principal_name,authorization_grant_type) "
                        + "values (?,?,?,'authorization_code')",
                id, "vhg-ui-test", principal);
    }

    private void insertConsent(String clientId, String principal) {
        jdbc.update("insert into oauth2_authorization_consent "
                        + "(registered_client_id,principal_name,authorities) values (?,?,?)",
                clientId, principal, "openid");
    }

    private int count(String table, String column, Object value) {
        Integer count = jdbc.queryForObject(
                "select count(*) from " + table + " where " + column + " = ?", Integer.class, value);
        return count == null ? 0 : count;
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }
}
