package com.vhgintelligence.rag.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proves the tenant is derived from the validated token only, and that the thread-local context
 * never survives the request (ADR-0002, ADR-0003).
 */
class TenantContextFilterTest {

    private static final String SPOOFED_HEADER = "X-Tenant-Id";

    private final TenantContextFilter filter = new TenantContextFilter(new JsonMapper());

    @AfterEach
    void reset() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
        MDC.clear();
    }

    @Test
    void takesTenantFromClaimAndIgnoresAClientSuppliedHeader() throws Exception {
        UUID claimed = UUID.randomUUID();
        authenticate(jwtWith("tenant_id", claimed.toString()));

        MockHttpServletRequest request = request();
        request.addHeader(SPOOFED_HEADER, UUID.randomUUID().toString());

        AtomicReference<TenantId> observed = new AtomicReference<>();
        AtomicReference<String> observedMdc = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            observed.set(TenantContext.current());
            observedMdc.set(MDC.get(TenantContext.MDC_KEY));
        });

        assertThat(observed.get()).isEqualTo(TenantId.of(claimed));
        assertThat(observedMdc.get()).isEqualTo(claimed.toString());
    }

    @Test
    void clearsContextAndMdcAfterTheRequest() throws Exception {
        authenticate(jwtWith("tenant_id", UUID.randomUUID().toString()));

        filter.doFilter(request(), new MockHttpServletResponse(), (req, res) -> {
        });

        assertThat(TenantContext.current()).isNull();
        assertThat(MDC.get(TenantContext.MDC_KEY)).isNull();
    }

    @Test
    void rejectsATokenWithoutTenantClaimWith403() throws Exception {
        authenticate(jwtWith("sub", "user-1"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(), response, (req, res) -> {
            throw new AssertionError("chain must not continue without a tenant");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getContentAsString()).contains("missing-tenant-claim");
        assertThat(TenantContext.current()).isNull();
    }

    @Test
    void rejectsAMalformedTenantClaimWith400() throws Exception {
        authenticate(jwtWith("tenant_id", "not-a-uuid"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(), response, (req, res) -> {
            throw new AssertionError("chain must not continue with an invalid tenant");
        });

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("invalid-tenant-id");
    }

    @Test
    void passesThroughUnauthenticatedRequestsForSpringSecurityToReject() throws Exception {
        AtomicBoolean chainCalled = new AtomicBoolean();

        filter.doFilter(request(), new MockHttpServletResponse(), (req, res) -> chainCalled.set(true));

        assertThat(chainCalled).isTrue();
        assertThat(TenantContext.current()).isNull();
    }

    private static MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", "/api/v1/chat");
    }

    private static void authenticate(Jwt jwt) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private static Jwt jwtWith(String claim, String value) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .claim(claim, value)
                .build();
    }
}
