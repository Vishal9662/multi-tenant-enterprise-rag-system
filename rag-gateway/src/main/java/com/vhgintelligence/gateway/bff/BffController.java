package com.vhgintelligence.gateway.bff;

import com.vhgintelligence.gateway.config.GatewayBffProperties;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/** Public BFF bootstrap endpoint and authenticated session token refresh. */
@RestController
@RequestMapping("/bff")
public class BffController {

    private static final Logger log = LoggerFactory.getLogger(BffController.class);
    private static final String REGISTRATION_ID = "vhg";
    private static final Duration REFRESH_TIMEOUT = Duration.ofSeconds(5);

    private final ServerOAuth2AuthorizedClientRepository authorizedClients;
    private final GatewayBffProperties properties;
    private final WebClient webClient;

    public BffController(ServerOAuth2AuthorizedClientRepository authorizedClients,
                         GatewayBffProperties properties) {
        this.authorizedClients = authorizedClients;
        this.properties = properties;
        this.webClient = WebClient.builder().build();
    }

    @GetMapping("/csrf")
    Mono<ResponseEntity<Void>> csrf(ServerWebExchange exchange) {
        Object deferredToken = exchange.getAttribute(CsrfToken.class.getName());
        if (deferredToken instanceof Mono<?> token) {
            return token.then(Mono.fromSupplier(() -> {
                log.debug("Issued BFF CSRF cookie");
                return ResponseEntity.noContent().build();
            }));
        }
        log.warn("BFF CSRF bootstrap request did not receive a CSRF token attribute");
        return Mono.just(ResponseEntity.noContent().build());
    }

    /**
     * Exchanges the session's refresh token for a new access token and stores it in the BFF
     * session. Used after server-side state changes that affect token claims (for example tenant
     * selection in auth-service). Tokens are never returned to the browser or logged.
     */
    @PostMapping("/refresh")
    Mono<ResponseEntity<Void>> refresh(ServerWebExchange exchange, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
        }
        return authorizedClients.loadAuthorizedClient(REGISTRATION_ID, authentication, exchange)
                .switchIfEmpty(Mono.error(new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No active session tokens")))
                .flatMap(client -> refreshTokens(client, authentication, exchange))
                .then(Mono.<ResponseEntity<Void>>fromSupplier(() -> ResponseEntity.noContent().build()))
                .onErrorResume(WebClientResponseException.class, error -> {
                    log.warn("BFF token refresh was rejected: registrationId={} status={}",
                            REGISTRATION_ID, error.getStatusCode().value());
                    return Mono.error(new ResponseStatusException(
                            HttpStatus.UNAUTHORIZED, "Session token refresh failed"));
                })
                .onErrorResume(error -> !(error instanceof ResponseStatusException), error -> {
                    log.warn("BFF token refresh failed: registrationId={} failureType={}",
                            REGISTRATION_ID, error.getClass().getSimpleName());
                    return Mono.error(new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE, "Session token refresh failed"));
                });
    }

    private Mono<Void> refreshTokens(OAuth2AuthorizedClient client, Authentication authentication,
                                     ServerWebExchange exchange) {
        if (client.getRefreshToken() == null) {
            return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No refresh token"));
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", client.getRefreshToken().getTokenValue());
        return webClient.post()
                .uri(tokenEndpoint())
                .headers(headers -> headers.setBasicAuth(properties.clientId(), properties.clientSecret()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(REFRESH_TIMEOUT)
                .flatMap(body -> {
                    String access = body.path("access_token").asString("");
                    if (access.isBlank()) {
                        log.warn("BFF token refresh response was missing an access token: registrationId={}",
                                REGISTRATION_ID);
                        return Mono.error(new ResponseStatusException(
                                HttpStatus.BAD_GATEWAY, "Token refresh response was incomplete"));
                    }
                    long expiresIn = body.path("expires_in").asLong(900);
                    Instant issuedAt = Instant.now();
                    OAuth2AccessToken accessToken = new OAuth2AccessToken(
                            OAuth2AccessToken.TokenType.BEARER, access, issuedAt,
                            issuedAt.plusSeconds(Math.max(1, expiresIn)));
                    String rotated = body.path("refresh_token").asString("");
                    OAuth2RefreshToken refreshToken = rotated.isBlank()
                            ? client.getRefreshToken()
                            : new OAuth2RefreshToken(rotated, issuedAt);
                    OAuth2AuthorizedClient updated = new OAuth2AuthorizedClient(
                            client.getClientRegistration(), authentication.getName(),
                            accessToken, refreshToken);
                    log.info("BFF session tokens refreshed: registrationId={} principal={} "
                                    + "expiresInSeconds={} refreshTokenRotated={}",
                            REGISTRATION_ID, authentication.getName(), expiresIn, !rotated.isBlank());
                    return authorizedClients.saveAuthorizedClient(updated, authentication, exchange);
                });
    }

    private String tokenEndpoint() {
        String issuer = StringUtils.hasText(properties.backchannelIssuer())
                ? properties.backchannelIssuer().trim()
                : properties.issuer().trim();
        return issuer.replaceAll("/+$", "") + "/oauth2/token";
    }
}
