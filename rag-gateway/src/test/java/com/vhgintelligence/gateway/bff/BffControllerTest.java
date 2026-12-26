package com.vhgintelligence.gateway.bff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.vhgintelligence.gateway.config.GatewayBffProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.web.server.ResponseStatusException;

class BffControllerTest {

    private HttpServer authServer;
    private final AtomicReference<String> tokenRequest = new AtomicReference<>();
    private final AtomicReference<String> authHeader = new AtomicReference<>();
    private volatile int tokenStatus = 200;
    private volatile String tokenBody = "{}";
    private ServerOAuth2AuthorizedClientRepository repository;
    private BffController controller;
    private final Authentication authentication =
            UsernamePasswordAuthenticationToken.authenticated("user@example.com", "n/a", java.util.List.of());
    private final MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.post("/bff/refresh").build());

    @BeforeEach
    void setUp() throws IOException {
        authServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authServer.createContext("/oauth2/token", this::handleToken);
        authServer.start();
        String backchannel = "http://127.0.0.1:" + authServer.getAddress().getPort();
        GatewayBffProperties properties = new GatewayBffProperties("https://public.example.test",
                backchannel, "gateway-client", "gateway-secret",
                "https://app.example.test/cb", true, "https://app.example.test");
        repository = mock(ServerOAuth2AuthorizedClientRepository.class);
        controller = new BffController(repository, properties);
    }

    @AfterEach
    void tearDown() {
        authServer.stop(0);
    }

    private void handleToken(HttpExchange exchange) throws IOException {
        tokenRequest.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        byte[] bytes = tokenBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(tokenStatus, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void refreshesTheSessionTokensAndStoresRotatedTokens() {
        OAuth2AuthorizedClient existing = authorizedClient();
        when(repository.loadAuthorizedClient(eq("vhg"), eq(authentication), eq(exchange)))
                .thenReturn(reactor.core.publisher.Mono.just(existing));
        when(repository.saveAuthorizedClient(any(), eq(authentication), eq(exchange)))
                .thenReturn(reactor.core.publisher.Mono.empty());
        tokenBody = "{\"access_token\":\"new-access\",\"token_type\":\"Bearer\",\"expires_in\":900,"
                + "\"refresh_token\":\"new-refresh\",\"scope\":\"openid vhg-api\"}";

        ResponseEntity<Void> response = controller.refresh(exchange, authentication).block();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        String basic = Base64.getEncoder().encodeToString("gateway-client:gateway-secret".getBytes(StandardCharsets.UTF_8));
        assertThat(authHeader.get()).isEqualTo("Basic " + basic);
        assertThat(tokenRequest.get()).contains("grant_type=refresh_token")
                .contains("refresh_token=old-refresh");
        ArgumentCaptor<OAuth2AuthorizedClient> captor = ArgumentCaptor.forClass(OAuth2AuthorizedClient.class);
        verify(repository).saveAuthorizedClient(captor.capture(), eq(authentication), eq(exchange));
        assertThat(captor.getValue().getAccessToken().getTokenValue()).isEqualTo("new-access");
        assertThat(captor.getValue().getRefreshToken().getTokenValue()).isEqualTo("new-refresh");
        assertThat(captor.getValue().getPrincipalName()).isEqualTo("user@example.com");
    }

    @Test
    void mapsRejectedRefreshToUnauthorizedWithoutLeakingDetails() {
        when(repository.loadAuthorizedClient(eq("vhg"), eq(authentication), eq(exchange)))
                .thenReturn(reactor.core.publisher.Mono.just(authorizedClient()));
        tokenStatus = 400;
        tokenBody = "{\"error\":\"invalid_grant\"}";

        assertThatThrownBy(() -> controller.refresh(exchange, authentication).block())
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void rejectsRefreshWithoutASessionClientOrAuthentication() {
        when(repository.loadAuthorizedClient(eq("vhg"), eq(authentication), eq(exchange)))
                .thenReturn(reactor.core.publisher.Mono.empty());
        assertThatThrownBy(() -> controller.refresh(exchange, authentication).block())
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));

        ResponseEntity<Void> anonymous = controller.refresh(exchange, null).block();
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static OAuth2AuthorizedClient authorizedClient() {
        ClientRegistration registration = ClientRegistration.withRegistrationId("vhg")
                .clientId("gateway-client")
                .clientSecret("gateway-secret")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://app.example.test/cb")
                .authorizationUri("https://public.example.test/oauth2/authorize")
                .tokenUri("https://public.example.test/oauth2/token")
                .scope("openid", "vhg-api")
                .build();
        Instant now = Instant.now();
        return new OAuth2AuthorizedClient(registration, "user@example.com",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "old-access", now, now.plusSeconds(60)),
                new OAuth2RefreshToken("old-refresh", now));
    }
}
