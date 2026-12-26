package com.vhgintelligence.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

class AuthApiAccessTest {

    @Test
    void authApiRequiresABearerJwtNotASessionPrincipal() {
        assertThat(authorize(AuthApiAccess.bearerOnly(), jwtToken(List.of()), "/api/v1/auth/me")).isTrue();
        assertThat(authorize(AuthApiAccess.bearerOnly(),
                new TestingAuthenticationToken("admin@vhg.local", "n/a"), "/api/v1/auth/me")).isFalse();
        assertThat(AuthApiAccess.bearerOnly().authorize(() -> null, context("/api/v1/auth/me")).isGranted())
                .isFalse();
    }

    @Test
    void adminApiRequiresThePlatformAdminAuthorityOnTheJwt() {
        assertThat(authorize(AuthApiAccess.platformAdmin(),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.ADMIN_AUTHORITY))),
                "/api/v1/auth/admin/tenants/x/members/invite")).isTrue();
        assertThat(authorize(AuthApiAccess.platformAdmin(), jwtToken(List.of()),
                "/api/v1/auth/admin/tenants/x/members/invite")).isFalse();
    }

    @Test
    void internalCleanupApiRequiresTheCleanupScope() {
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/cleanup")).isTrue();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.INTERNAL_PROVISIONING_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/cleanup")).isFalse();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.ADMIN_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/cleanup")).isFalse();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY),
                jwtToken(List.of()), "/api/v1/auth/internal/tenants/x/cleanup")).isFalse();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY),
                new TestingAuthenticationToken("client", "n/a"),
                "/api/v1/auth/internal/tenants/x/cleanup")).isFalse();
    }

    @Test
    void internalProvisioningApiRequiresTheProvisioningScope() {
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_PROVISIONING_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.INTERNAL_PROVISIONING_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/provision")).isTrue();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_PROVISIONING_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.INTERNAL_CLEANUP_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/provision")).isFalse();
        assertThat(authorize(AuthApiAccess.serviceClient(AuthApiAccess.INTERNAL_PROVISIONING_AUTHORITY),
                jwtToken(List.of(new SimpleGrantedAuthority(AuthApiAccess.ADMIN_AUTHORITY))),
                "/api/v1/auth/internal/tenants/x/provision")).isFalse();
    }

    @Test
    void csrfStaysRequiredForCookieWritesAndFormLogin() {
        assertThat(AuthApiAccess.csrfExempt().matches(request("POST", "/api/v1/auth/me", null))).isFalse();
        assertThat(AuthApiAccess.csrfExempt().matches(
                request("POST", "/api/v1/auth/me", "Basic dXNlcjpwYXNz"))).isFalse();
        assertThat(AuthApiAccess.csrfExempt().matches(request("POST", "/login", null))).isFalse();
        assertThat(AuthApiAccess.csrfExempt().matches(request("GET", "/api/v1/auth/me", null))).isFalse();
        assertThat(AuthApiAccess.csrfExempt().matches(request("POST", "/api/v1/rag/documents", null))).isFalse();
    }

    @Test
    void csrfIsExemptForRelayedBearerWritesAndPublicInvitationAcceptance() {
        assertThat(AuthApiAccess.csrfExempt().matches(
                request("POST", "/api/v1/auth/admin/tenants/x/members/invite", "Bearer abc"))).isTrue();
        assertThat(AuthApiAccess.csrfExempt().matches(
                request("POST", "/api/v1/auth/me", "bearer abc"))).isTrue();
        assertThat(AuthApiAccess.csrfExempt().matches(
                request("POST", AuthApiAccess.INVITATION_ACCEPT, null))).isTrue();
    }

    private static boolean authorize(
            org.springframework.security.authorization.AuthorizationManager<RequestAuthorizationContext> manager,
            Authentication authentication, String path) {
        return manager.authorize(() -> authentication, context(path)).isGranted();
    }

    private static JwtAuthenticationToken jwtToken(List<SimpleGrantedAuthority> authorities) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("sub", "admin@vhg.local")
                .build();
        return new JwtAuthenticationToken(jwt, authorities);
    }

    private static RequestAuthorizationContext context(String path) {
        return new RequestAuthorizationContext(request("GET", path, null));
    }

    private static MockHttpServletRequest request(String method, String path, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }
}
