package com.vhgintelligence.gateway.bff;

import com.vhgintelligence.gateway.config.GatewayBffProperties;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.logout.ServerLogoutHandler;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Revokes the stored refresh token before the standard logout handlers invalidate the session. */
public class BffLogoutHandler implements ServerLogoutHandler {

    private static final Logger log = LoggerFactory.getLogger(BffLogoutHandler.class);
    private static final String REGISTRATION_ID = "vhg";

    private final ServerOAuth2AuthorizedClientRepository authorizedClients;
    private final WebClient webClient;
    private final GatewayBffProperties properties;

    public BffLogoutHandler(ServerOAuth2AuthorizedClientRepository authorizedClients,
                            GatewayBffProperties properties) {
        this.authorizedClients = authorizedClients;
        this.properties = properties;
        this.webClient = WebClient.builder().build();
    }

    @Override
    public Mono<Void> logout(WebFilterExchange webFilterExchange, Authentication authentication) {
        ServerWebExchange exchange = webFilterExchange.getExchange();
        if (authentication == null) {
            return Mono.empty();
        }

        return authorizedClients.<OAuth2AuthorizedClient>loadAuthorizedClient(
                        REGISTRATION_ID, authentication, exchange)
                .flatMap(client -> revokeRefreshToken(client)
                        .then(authorizedClients.removeAuthorizedClient(REGISTRATION_ID, authentication, exchange)))
                .then();
    }

    private Mono<Void> revokeRefreshToken(OAuth2AuthorizedClient client) {
        if (client.getRefreshToken() == null) {
            log.info("BFF logout has no refresh token to revoke: registrationId={}", REGISTRATION_ID);
            return Mono.empty();
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", client.getRefreshToken().getTokenValue());
        form.add("token_type_hint", "refresh_token");
        String issuer = properties.issuer().replaceAll("/+$", "");
        return webClient.post()
                .uri(issuer + "/oauth2/revoke")
                .headers(headers -> headers.setBasicAuth(properties.clientId(), properties.clientSecret()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .toBodilessEntity()
                .timeout(Duration.ofSeconds(3))
                .then()
                .doOnSuccess(ignored -> log.info("BFF refresh token revoked: registrationId={}", REGISTRATION_ID))
                .onErrorResume(error -> {
                    log.warn("BFF refresh token revocation failed; local session will still be cleared: "
                                    + "registrationId={} failureType={}",
                            REGISTRATION_ID, error.getClass().getSimpleName());
                    return Mono.empty();
                });
    }
}
