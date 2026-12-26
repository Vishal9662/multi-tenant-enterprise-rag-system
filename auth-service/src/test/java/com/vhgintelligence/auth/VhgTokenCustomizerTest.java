package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vhgintelligence.auth.config.AuthProperties;
import com.vhgintelligence.auth.identity.IdentityRepository;
import com.vhgintelligence.auth.identity.TenantSelectionResolver;
import com.vhgintelligence.auth.identity.VhgTokenCustomizer;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

class VhgTokenCustomizerTest extends AuthIntegrationTest {

    @Autowired IdentityRepository identities;
    @Autowired TenantSelectionResolver selections;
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
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT','TENANT-READER','t',now())", roleId);
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now())",
                membershipId, tenantId, userId);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())", membershipId, roleId);

        VhgTokenCustomizer customizer = customizer();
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
        assertThat((List<String>) built.getClaim("tenant_roles")).containsExactly("TENANT-READER");
        assertThat(built.getClaimAsString("vhg_user_id")).isEqualTo(userId.toString());
    }

    @Test
    void omitsTenantClaimsForMultipleMembershipsUntilServerSideSelectionIsStored() {
        UUID userId = UUID.randomUUID();
        String email = "multi-" + userId + "@example.com";
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID roleA = UUID.randomUUID();
        UUID roleB = UUID.randomUUID();
        String nameA = "MULTI_A_" + userId.toString().substring(0, 8).toUpperCase();
        String nameB = "MULTI_B_" + userId.toString().substring(0, 8).toUpperCase();
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) values (?,?,?,?,true,?,now(),now())",
                userId, email, "Multi", "ACTIVE", "{noop}x");
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'a',now())", roleA, nameA);
        jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'b',now())", roleB, nameB);
        UUID membershipA = UUID.randomUUID();
        UUID membershipB = UUID.randomUUID();
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now())",
                membershipA, tenantA, userId);
        jdbc.update("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now())",
                membershipB, tenantB, userId);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())", membershipA, roleA);
        jdbc.update("insert into membership_roles (membership_id,role_id,assigned_at) values (?,?,now())", membershipB, roleB);

        VhgTokenCustomizer customizer = customizer();
        JwtClaimsSet withoutSelection = runCustomizer(customizer, email);
        assertThat(withoutSelection.getClaimAsString("tenant_id")).isNull();
        assertThat((List<String>) withoutSelection.getClaim("tenant_roles")).isNull();

        jdbc.update("update users set selected_tenant_id = ? where id = ?", tenantB, userId);
        JwtClaimsSet selectedB = runCustomizer(customizer, email);
        assertThat(selectedB.getClaimAsString("tenant_id")).isEqualTo(tenantB.toString());
        assertThat((List<String>) selectedB.getClaim("tenant_roles")).containsExactly(nameB);

        // A stored selection that no longer names an ACTIVE membership is ignored (fail closed).
        jdbc.update("update users set selected_tenant_id = ? where id = ?", UUID.randomUUID(), userId);
        JwtClaimsSet staleSelection = runCustomizer(customizer, email);
        assertThat(staleSelection.getClaimAsString("tenant_id")).isNull();
        assertThat((List<String>) staleSelection.getClaim("tenant_roles")).isNull();

        // When only one ACTIVE membership remains it is selected automatically again.
        jdbc.update("update tenant_memberships set status = 'DISABLED' where id = ?", membershipB);
        JwtClaimsSet singleRemaining = runCustomizer(customizer, email);
        assertThat(singleRemaining.getClaimAsString("tenant_id")).isEqualTo(tenantA.toString());
        assertThat((List<String>) singleRemaining.getClaim("tenant_roles")).containsExactly(nameA);
    }

    @Test
    void deniesTokenIssuanceAndRefreshForInactiveIdentities() {
        UUID userId = UUID.randomUUID();
        String email = "inactive-" + userId + "@example.com";
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                        + "values (?,?,?,?,true,?,now(),now())",
                userId, email, "Inactive", "DISABLED", "{noop}x");
        VhgTokenCustomizer customizer = customizer();

        assertThatThrownBy(() -> customizer.customize(contextFor(email)))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .satisfies(error -> assertThat(((OAuth2AuthenticationException) error).getError().getErrorCode())
                        .isEqualTo("invalid_grant"));

        jdbc.update("update users set status = 'ACTIVE', email_verified = false where id = ?", userId);
        assertThatThrownBy(() -> customizer.customize(contextFor(email)))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    private VhgTokenCustomizer customizer() {
        return new VhgTokenCustomizer(identities, selections, authProperties);
    }

    private static JwtClaimsSet runCustomizer(VhgTokenCustomizer customizer, String email) {
        JwtEncodingContext context = contextFor(email);
        customizer.customize(context);
        return context.getClaims().build();
    }

    private static JwtEncodingContext contextFor(String email) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer("http://localhost:8083").subject(email)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        return JwtEncodingContext.with(JwsHeader.with(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256),
                        claims)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .principal(new TestingAuthenticationToken(email, "n/a", "ROLE_USER"))
                .registeredClient(org.springframework.security.oauth2.server.authorization.client.RegisteredClient
                        .withId("id").clientId("c").clientSecret("s")
                        .clientAuthenticationMethod(org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE)
                        .redirectUri("http://localhost/cb").scope("openid").build())
                .build();
    }
}
