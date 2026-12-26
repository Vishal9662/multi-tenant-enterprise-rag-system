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

class IdentityAdminEndpointTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void platformAdminCanInviteAndActivateMembership() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                adminId, "admin@example.com", "Admin", "ACTIVE", "{noop}x");
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, "member@example.com", "Member", "ACTIVE", "{noop}x");
        ensureRole("TENANT-ADMIN");
        jdbc.update("insert into platform_memberships (user_id,role_id,assigned_at) values (?,'00000000-0000-0000-0000-000000000001',now())", adminId);

        String adminToken = token("admin@example.com", List.of("vhg-platform-admin"));

        HttpResponse<String> invite = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/admin/tenants/" + tenantId + "/members/invite"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"member@example.com\",\"roleNames\":[\"tenant-admin\"]}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(invite.statusCode()).isEqualTo(200);
        assertThat(invite.body()).contains("\"status\":\"INVITED\"");
        assertThat(invite.body()).contains("\"TENANT-ADMIN\"");

        HttpResponse<String> activate = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/admin/tenants/" + tenantId + "/members/activate"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"member@example.com\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(activate.statusCode()).isEqualTo(200);
        assertThat(activate.body()).contains("\"status\":\"ACTIVE\"");
    }

    @Test
    void nonAdminCannotInvite() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, "user@example.com", "User", "ACTIVE", "{noop}x");
        String token = token("user@example.com", List.of());
        HttpResponse<String> invite = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/admin/tenants/" + tenantId + "/members/invite"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"user@example.com\",\"roleNames\":[\"tenant-user\"]}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(invite.statusCode()).isIn(401, 403);
    }

    private void ensureRole(String roleName) {
        if (jdbc.query("select id from roles where scope='TENANT' and name=?",
                (rs, row) -> UUID.fromString(rs.getString("id")), roleName).isEmpty()) {
            jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'t',now())",
                    UUID.randomUUID(), roleName);
        }
    }

    private String token(String subject, List<String> roles) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(jwkSource);
        return encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("roles", roles)
                .build())).getTokenValue();
    }
}
