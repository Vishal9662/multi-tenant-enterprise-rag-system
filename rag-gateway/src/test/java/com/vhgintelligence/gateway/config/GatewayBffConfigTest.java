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

    @Test
    void registersTheConfidentialVhgAuthorizationCodeClient() {
        ReactiveClientRegistrationRepository repository = config.clientRegistrationRepository(
                new GatewayBffProperties("https://login.example.test", "gateway-client", "server-secret",
                        "https://app.example.test/login/oauth2/code/vhg", true, "https://app.example.test"));

        var registration = repository.findByRegistrationId("vhg").block();
        assertThat(registration).isNotNull();
        assertThat(registration.getClientSecret()).isEqualTo("server-secret");
        assertThat(registration.getRedirectUri()).isEqualTo("https://app.example.test/login/oauth2/code/vhg");
        assertThat(registration.getProviderDetails().getIssuerUri()).isEqualTo("https://login.example.test");
        assertThat(registration.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://login.example.test/oauth2/authorize");
    }

    @Test
    void failsClosedWhenTheBffClientSecretIsMissing() {
        assertThatThrownBy(() -> config.clientRegistrationRepository(
                new GatewayBffProperties("https://login.example.test", "gateway-client", " ",
                        "https://app.example.test/login/oauth2/code/vhg", true, "https://app.example.test")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Set vhg.bff.client-secret.");
    }

    @Test
    void sessionCookieIsHttpOnlySecureAndSameSiteLax() {
        var resolver = config.webSessionIdResolver(
                new GatewayBffProperties("https://login.example.test", "gateway-client", "server-secret", "/callback", true, "https://app.example.test"));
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
                new GatewayBffProperties("http://localhost:8080", "gateway-client", "server-secret", "/callback", false, "http://localhost:8080"));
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
