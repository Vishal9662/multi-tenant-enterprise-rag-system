package com.vhgintelligence.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class GatewayBffSecurityTest {

    @Test
    void csrfMatcherProtectsUnsafeBffAndApiRequests() {
        assertThat(matches(MockServerHttpRequest.post("/bff/logout").build())).isTrue();
        assertThat(matches(MockServerHttpRequest.delete("/api/v1/rag/documents/123").build())).isTrue();
        assertThat(matches(MockServerHttpRequest.patch("/api/v1/admin/tenants/123").build())).isTrue();
    }

    @Test
    void csrfMatcherAllowsSafeRequestsAndIdentityProviderProtocolPosts() {
        assertThat(matches(MockServerHttpRequest.get("/bff/csrf").build())).isFalse();
        assertThat(matches(MockServerHttpRequest.post("/oauth2/token").build())).isFalse();
        assertThat(matches(MockServerHttpRequest.post("/login").build())).isFalse();
    }

    @Test
    void csrfMatcherExemptsBearerWritesButNotCookieSessionWrites() {
        assertThat(matches(MockServerHttpRequest.post("/api/v1/rag/documents")
                .header("Authorization", "Bearer token").build())).isFalse();
        assertThat(matches(MockServerHttpRequest.delete("/api/v1/rag/documents/123")
                .header("Authorization", "bearer token").build())).isFalse();
        assertThat(matches(MockServerHttpRequest.post("/api/v1/rag/documents")
                .header("Authorization", "Basic abc").build())).isTrue();
        assertThat(matches(MockServerHttpRequest.post("/api/v1/rag/documents")
                .header("Cookie", "VHGSESSION=abc").build())).isTrue();
    }

    private static boolean matches(MockServerHttpRequest request) {
        return GatewaySecurityConfig.browserWriteMatcher()
                .matches(MockServerWebExchange.from(request))
                .block()
                .isMatch();
    }
}
