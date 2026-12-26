package com.vhgintelligence.gateway.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.vhgintelligence.gateway.config.AdminSecurityProperties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import reactor.core.publisher.Mono;

class AdminAwareOidcUserServiceTest {

    private final AdminSecurityProperties adminProperties =
            new AdminSecurityProperties("roles", "vhg-platform-admin");

    @Test
    void copiesRoleAuthoritiesFromTheAccessTokenOntoTheSessionPrincipal() {
        OidcUser user = sessionUser();
        AdminAwareOidcUserService service = serviceReturning(user,
                token -> Mono.just(Jwt.withTokenValue(token).header("alg", "RS256")
                        .claim("roles", List.of("vhg-platform-admin"))
                        .build()));

        OidcUser loaded = service.loadUser(request()).block();

        assertThat(loaded).isNotNull();
        assertThat(loaded.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_openid", "ROLE_vhg-platform-admin");
        assertThat(loaded.getClaims()).containsEntry("sub", "admin@vhg.local");
        assertThat(loaded.getIdToken()).isEqualTo(user.getIdToken());
    }

    @Test
    void sessionPrincipalSurvivesRedisJdkSerializationRoundTrip() throws Exception {
        OidcUser user = sessionUser();
        AdminAwareOidcUserService service = serviceReturning(user,
                token -> Mono.just(Jwt.withTokenValue(token).header("alg", "RS256")
                        .claim("roles", List.of("vhg-platform-admin"))
                        .build()));
        OidcUser loaded = service.loadUser(request()).block();

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(loaded);
        }
        OidcUser restored;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            restored = (OidcUser) in.readObject();
        }

        assertThat(restored.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_openid", "ROLE_vhg-platform-admin");
        assertThat(restored.getClaims()).containsEntry("sub", "admin@vhg.local");
        assertThat(restored.getIdToken()).isEqualTo(user.getIdToken());
    }

    @Test
    void leavesThePrincipalUnchangedWhenTheAccessTokenHasNoRoles() {
        OidcUser user = sessionUser();
        AdminAwareOidcUserService service = serviceReturning(user,
                token -> Mono.just(Jwt.withTokenValue(token).header("alg", "RS256")
                        .claim("sub", "admin@vhg.local")
                        .build()));

        OidcUser loaded = service.loadUser(request()).block();

        assertThat(loaded).isSameAs(user);
        assertThat(loaded.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_openid");
    }

    @Test
    void keepsLoginButOmitsAdminAuthorityWhenTheAccessTokenCannotBeDecoded() {
        OidcUser user = sessionUser();
        AdminAwareOidcUserService service = serviceReturning(user,
                token -> Mono.error(new JwtException("token decode failed")));

        OidcUser loaded = service.loadUser(request()).block();

        assertThat(loaded).isSameAs(user);
        assertThat(loaded.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .doesNotContain("ROLE_vhg-platform-admin");
    }

    private AdminAwareOidcUserService serviceReturning(
            OidcUser user, org.springframework.security.oauth2.jwt.ReactiveJwtDecoder decoder) {
        return new AdminAwareOidcUserService(request -> Mono.just(user), decoder, adminProperties);
    }

    private static OidcUser sessionUser() {
        OidcIdToken idToken = new OidcIdToken("id-token", Instant.now(), Instant.now().plusSeconds(300),
                Map.of("sub", "admin@vhg.local"));
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("SCOPE_openid")), idToken);
    }

    private static OidcUserRequest request() {
        ClientRegistration registration = ClientRegistration.withRegistrationId("vhg")
                .clientId("gateway-client")
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:8080/login/oauth2/code/vhg")
                .authorizationUri("http://localhost:8083/oauth2/authorize")
                .tokenUri("http://localhost:8083/oauth2/token")
                .build();
        OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                "access-token", Instant.now(), Instant.now().plusSeconds(300));
        OidcIdToken idToken = new OidcIdToken("id-token", Instant.now(), Instant.now().plusSeconds(300),
                Map.of("sub", "admin@vhg.local"));
        return new OidcUserRequest(registration, accessToken, idToken);
    }
}
