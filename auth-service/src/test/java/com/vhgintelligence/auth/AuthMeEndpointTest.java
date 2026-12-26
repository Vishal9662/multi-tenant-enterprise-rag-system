package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class AuthMeEndpointTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void meReturnsIdentityMembershipsAndRoles() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID membershipId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, "alice@example.com", "Alice", "ACTIVE", "{noop}x");
        if (jdbc.queryForList("select id from roles where scope='TENANT' and name='TENANT-ADMIN'", UUID.class)
                .isEmpty()) {
            jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT','TENANT-ADMIN','t',now())", roleId);
        }
        roleId = jdbc.queryForObject("select id from roles where scope='TENANT' and name='TENANT-ADMIN'", UUID.class);
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now())",
                membershipId, tenantId, userId);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())", membershipId, roleId);
        jdbc.update("insert into platform_memberships (user_id,role_id,assigned_at) values (?,'00000000-0000-0000-0000-000000000001',now())", userId);

        NimbusJwtEncoder encoder = new NimbusJwtEncoder(jwkSource);
        String token = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject("alice@example.com")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("scope", List.of("vhg-api"))
                .build())).getTokenValue();

        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/me"))
                .header("Authorization", "Bearer " + token)
                .GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"email\":\"alice@example.com\"");
        assertThat(response.body()).contains("\"vhg-platform-admin\"");
        assertThat(response.body()).contains("\"TENANT-ADMIN\"");
        assertThat(response.body()).contains(tenantId.toString());
    }

    @Test
    void meRejectsDisabledIdentityEvenWithAValidToken() throws Exception {
        assertInactiveIdentityRejected("DISABLED", true);
    }

    @Test
    void meRejectsUnverifiedIdentityEvenWithAValidToken() throws Exception {
        assertInactiveIdentityRejected("ACTIVE", false);
    }

    @Test
    void selectsATenantForMultiMembershipUserAndAuditsTheChoice() throws Exception {
        UUID userId = UUID.randomUUID();
        String email = "multi-" + userId + "@example.com";
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID tenantC = UUID.randomUUID();
        UUID disabledTenant = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, email, "Multi", "ACTIVE", "{noop}x");
        UUID roleA = UUID.randomUUID();
        UUID roleB = UUID.randomUUID();
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'a',now())",
                roleA, "SEL_A_" + userId.toString().substring(0, 8).toUpperCase());
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'b',now())",
                roleB, "SEL_B_" + userId.toString().substring(0, 8).toUpperCase());
        insertMembership(UUID.randomUUID(), tenantA, userId, "ACTIVE", roleA);
        insertMembership(UUID.randomUUID(), tenantB, userId, "ACTIVE", roleB);
        insertMembership(UUID.randomUUID(), tenantC, userId, "INVITED", roleA);
        insertMembership(UUID.randomUUID(), disabledTenant, userId, "DISABLED", roleA);
        String token = jwt(email);

        HttpResponse<String> before = send(token, "GET", "/api/v1/auth/me", null);
        assertThat(before.statusCode()).isEqualTo(200);
        assertThat(before.body()).contains("\"activeTenantId\":null");
        assertThat(before.body()).contains("\"activeTenantRoles\":[]");

        HttpResponse<String> selected = send(token, "PUT", "/api/v1/auth/me/tenant",
                "{\"tenantId\":\"" + tenantA + "\"}");
        assertThat(selected.statusCode()).isEqualTo(200);
        assertThat(selected.body()).contains("\"activeTenantId\":\"" + tenantA + "\"");
        assertThat(selected.body()).contains("SEL_A_");
        assertThat(jdbc.queryForObject(
                "select selected_tenant_id from users where id = ?", UUID.class, userId))
                .isEqualTo(tenantA);
        assertThat(jdbc.queryForObject(
                "select count(*) from identity_audit_events where event_type='TENANT_SELECTED' "
                        + "and user_id=? and tenant_id=?", Integer.class, userId, tenantA))
                .isEqualTo(1);

        // Selecting another active tenant replaces the previous selection.
        HttpResponse<String> switched = send(token, "PUT", "/api/v1/auth/me/tenant",
                "{\"tenantId\":\"" + tenantB + "\"}");
        assertThat(switched.statusCode()).isEqualTo(200);
        assertThat(switched.body()).contains("\"activeTenantId\":\"" + tenantB + "\"");
        assertThat(switched.body()).contains("SEL_B_");

        // INVITED, DISABLED, unknown tenants, and malformed bodies are rejected.
        assertThat(send(token, "PUT", "/api/v1/auth/me/tenant",
                "{\"tenantId\":\"" + tenantC + "\"}").statusCode()).isEqualTo(403);
        assertThat(send(token, "PUT", "/api/v1/auth/me/tenant",
                "{\"tenantId\":\"" + disabledTenant + "\"}").statusCode()).isEqualTo(403);
        assertThat(send(token, "PUT", "/api/v1/auth/me/tenant",
                "{\"tenantId\":\"" + UUID.randomUUID() + "\"}").statusCode()).isEqualTo(403);
        assertThat(send(token, "PUT", "/api/v1/auth/me/tenant", "{}").statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject(
                "select count(*) from identity_audit_events where event_type='TENANT_SELECTED' "
                        + "and user_id=?", Integer.class, userId))
                .isEqualTo(2);
    }

    @Test
    void tenantSelectionRequiresABearerToken() throws Exception {
        HttpResponse<String> anonymous = client.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/auth/me/tenant"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"tenantId\":\"" + UUID.randomUUID() + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        // An anonymous cookie-less write is rejected (CSRF/authentication before any selection).
        assertThat(anonymous.statusCode()).isIn(401, 403);
    }

    private void insertMembership(UUID membershipId, UUID tenantId, UUID userId, String status, UUID roleId) {
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,?,now(),now())",
                membershipId, tenantId, userId, status);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())",
                membershipId, roleId);
    }

    private String jwt(String email) {
        return new NimbusJwtEncoder(jwkSource).encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject(email)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("scope", List.of("vhg-api"))
                .build())).getTokenValue();
    }

    private HttpResponse<String> send(String token, String method, String path, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertInactiveIdentityRejected(String status, boolean emailVerified) throws Exception {
        UUID userId = UUID.randomUUID();
        String email = "inactive-" + userId + "@example.com";
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                        + "values (?,?,?,?,?,?,now(),now())",
                userId, email, "Inactive", status, emailVerified, "{noop}x");

        NimbusJwtEncoder encoder = new NimbusJwtEncoder(jwkSource);
        String token = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject(email)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("scope", List.of("vhg-api"))
                .build())).getTokenValue();

        HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/auth/me"))
                .header("Authorization", "Bearer " + token)
                .GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("Account is not active");
    }
}
