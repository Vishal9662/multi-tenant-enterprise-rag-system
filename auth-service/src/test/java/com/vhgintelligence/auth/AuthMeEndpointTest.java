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
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT','tenant-admin','t',now())", roleId);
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
        assertThat(response.body()).contains("\"tenant-admin\"");
        assertThat(response.body()).contains(tenantId.toString());
    }
}
