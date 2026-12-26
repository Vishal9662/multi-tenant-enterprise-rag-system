package com.vhgintelligence.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.web.server.csrf.DefaultCsrfToken;

class GatewayBffConfigTest {

    private final GatewayBffConfig config = new GatewayBffConfig();

    private static GatewayBffProperties properties(String issuer, String backchannel, String secret,
                                                   String redirectUri, boolean secureCookie, String uiBaseUrl) {
        return new GatewayBffProperties(issuer, backchannel, "gateway-client", secret,
                redirectUri, secureCookie, uiBaseUrl);
    }

    @Test
    void registersTheConfidentialVhgAuthorizationCodeClient() {
        ReactiveClientRegistrationRepository repository = config.clientRegistrationRepository(
                properties("https://login.example.test", "", "server-secret",
                        "https://app.example.test/login/oauth2/code/vhg", true, "https://app.example.test"));

        var registration = repository.findByRegistrationId("vhg").block();
        assertThat(registration).isNotNull();
        assertThat(registration.getClientSecret()).isEqualTo("server-secret");
        assertThat(registration.getRedirectUri()).isEqualTo("https://app.example.test/login/oauth2/code/vhg");
        assertThat(registration.getProviderDetails().getIssuerUri()).isEqualTo("https://login.example.test");
        assertThat(registration.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://login.example.test/oauth2/authorize");
        assertThat(registration.getProviderDetails().getTokenUri())
                .isEqualTo("https://login.example.test/oauth2/token");
    }

    @Test
    void usesInternalBackchannelForServerCallsButPublicIssuerForRedirectAndValidation() {
        ReactiveClientRegistrationRepository repository = config.clientRegistrationRepository(
                properties("https://login.example.test", "http://auth-service:8083/", "server-secret",
                        "https://app.example.test/login/oauth2/code/vhg", true, "https://app.example.test"));

        var provider = repository.findByRegistrationId("vhg").block().getProviderDetails();
        assertThat(provider.getAuthorizationUri()).isEqualTo("https://login.example.test/oauth2/authorize");
        assertThat(provider.getIssuerUri()).isEqualTo("https://login.example.test");
        assertThat(provider.getTokenUri()).isEqualTo("http://auth-service:8083/oauth2/token");
        assertThat(provider.getUserInfoEndpoint().getUri().toString())
                .isEqualTo("http://auth-service:8083/userinfo");
        assertThat(provider.getJwkSetUri()).isEqualTo("http://auth-service:8083/oauth2/jwks");
    }

    @Test
    void failsClosedWhenTheBffClientSecretIsMissing() {
        assertThatThrownBy(() -> config.clientRegistrationRepository(
                properties("https://login.example.test", "", " ",
                        "https://app.example.test/login/oauth2/code/vhg", true, "https://app.example.test")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Set vhg.bff.client-secret.");
    }

    @Test
    void sessionCookieIsHttpOnlySecureAndSameSiteLax() {
        var resolver = config.webSessionIdResolver(
                properties("https://login.example.test", "", "server-secret", "/callback", true,
                        "https://app.example.test"));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/").build());
        resolver.setSessionId(exchange, "opaque-session-id");

        ResponseCookie cookie = exchange.getResponse().getCookies().getFirst("VHGSESSION");
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.getPath()).isEqualTo("/");
    }

    @Test
    void csrfCookieIsReadableByAngularAndUsesConfiguredTransportFlags() {
        var repository = config.csrfTokenRepository(
                properties("http://localhost:8080", "", "server-secret", "/callback", false,
                        "http://localhost:8080"));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/").build());
        repository.saveToken(exchange, new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "opaque-csrf-token")).block();

        ResponseCookie cookie = exchange.getResponse().getCookies().getFirst("XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isFalse();
        assertThat(cookie.isSecure()).isFalse();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.getPath()).isEqualTo("/");
    }
}
