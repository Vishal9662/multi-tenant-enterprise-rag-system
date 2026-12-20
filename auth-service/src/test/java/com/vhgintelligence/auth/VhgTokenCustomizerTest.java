package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.vhgintelligence.auth.config.AuthProperties;
import com.vhgintelligence.auth.identity.IdentityRepository;
import com.vhgintelligence.auth.identity.VhgTokenCustomizer;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

class VhgTokenCustomizerTest extends AuthIntegrationTest {

    @Autowired IdentityRepository identities;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthProperties authProperties;

    @Test
    void addsTenantAndRoleClaimsForSingleActiveMembership() {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID membershipId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, "bob@example.com", "Bob", "ACTIVE", "{noop}x");
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT','tenant-reader','t',now())", roleId);
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now())",
                membershipId, tenantId, userId);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())", membershipId, roleId);

        VhgTokenCustomizer customizer = new VhgTokenCustomizer(identities, authProperties);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer("http://localhost:8083").subject("bob@example.com")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        JwtEncodingContext context = JwtEncodingContext.with(JwsHeader.with(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256), claims)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .principal(new TestingAuthenticationToken("bob@example.com", "n/a", "ROLE_USER"))
                .registeredClient(org.springframework.security.oauth2.server.authorization.client.RegisteredClient.withId("id")
                        .clientId("c").clientSecret("s")
                        .clientAuthenticationMethod(org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE)
                        .redirectUri("http://localhost/cb").scope("openid").build())
                .build();
        customizer.customize(context);

        JwtClaimsSet built = claims.build();
        assertThat(built.getAudience()).containsExactly(authProperties.apiAudience());
        assertThat(built.getClaimAsString("tenant_id")).isEqualTo(tenantId.toString());
        assertThat((List<String>) built.getClaim("tenant_roles")).containsExactly("tenant-reader");
        assertThat(built.getClaimAsString("vhg_user_id")).isEqualTo(userId.toString());
    }
}
