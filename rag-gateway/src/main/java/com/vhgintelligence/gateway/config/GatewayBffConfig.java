package com.vhgintelligence.gateway.config;

import com.vhgintelligence.gateway.bff.AdminAwareOidcUserService;
import com.vhgintelligence.gateway.bff.BffLogoutHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.DefaultReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcReactiveOAuth2UserService;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.DefaultReactiveOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.ReactiveOAuth2UserService;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRepository;
import org.springframework.web.server.session.CookieWebSessionIdResolver;
import org.springframework.web.server.session.WebSessionIdResolver;
import org.springframework.util.StringUtils;

/** OAuth client and cookie settings for the gateway's browser BFF session. */
@Configuration
@EnableConfigurationProperties(GatewayBffProperties.class)
public class GatewayBffConfig {

    private static final Logger log = LoggerFactory.getLogger(GatewayBffConfig.class);

    @Bean
    ReactiveClientRegistrationRepository clientRegistrationRepository(GatewayBffProperties properties) {
        String issuer = required(properties.issuer(), "vhg.bff.issuer").replaceAll("/+$", "");
        // Browser-facing endpoints keep the public issuer; server-to-server calls use the internal
        // Compose/VPC URL when provided so containers never hairpin through a public hostname.
        String backchannel = StringUtils.hasText(properties.backchannelIssuer())
                ? required(properties.backchannelIssuer(), "vhg.bff.backchannel-issuer").replaceAll("/+$", "")
                : issuer;
        String clientId = required(properties.clientId(), "vhg.bff.client-id");
        String clientSecret = required(properties.clientSecret(), "vhg.bff.client-secret");
        String redirectUri = required(properties.redirectUri(), "vhg.bff.redirect-uri");

        ClientRegistration registration = ClientRegistration.withRegistrationId("vhg")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirectUri)
                .scope(OidcScopes.OPENID, OidcScopes.PROFILE, "vhg-api")
                .authorizationUri(issuer + "/oauth2/authorize")
                .tokenUri(backchannel + "/oauth2/token")
                .userInfoUri(backchannel + "/userinfo")
                .userNameAttributeName(IdTokenClaimNames.SUB)
                .jwkSetUri(backchannel + "/oauth2/jwks")
                // Issuer validation still uses the public URI: tokens carry the public issuer.
                .issuerUri(issuer)
                .clientName("VHG Intelligence")
                .build();
        log.info("Configured VHG browser BFF OAuth client: externalIssuer={} backchannelIssuer={} "
                        + "redirectUri={}", issuer, backchannel, redirectUri);
        return new InMemoryReactiveClientRegistrationRepository(registration);
    }

    /**
     * OIDC session principal used by the BFF login. It copies platform role authorities from the
     * access token so {@code /api/v1/admin/**} can be guarded at the edge for browser sessions too;
     * Spring Security's OAuth2LoginSpec picks up this typed bean automatically.
     */
    @Bean
    ReactiveOAuth2UserService<OidcUserRequest, OidcUser> oidcUserService(
            ReactiveJwtDecoder jwtDecoder, AdminSecurityProperties adminProperties) {
        OidcReactiveOAuth2UserService delegate = new OidcReactiveOAuth2UserService();
        delegate.setOauth2UserService(new DefaultReactiveOAuth2UserService());
        return new AdminAwareOidcUserService(delegate, jwtDecoder, adminProperties);
    }

    @Bean
    ServerOAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new WebSessionServerOAuth2AuthorizedClientRepository();
    }

    @Bean
    BffLogoutHandler bffLogoutHandler(ServerOAuth2AuthorizedClientRepository authorizedClients,
                                      GatewayBffProperties properties) {
        return new BffLogoutHandler(authorizedClients, properties);
    }

    @Bean
    ReactiveOAuth2AuthorizedClientManager authorizedClientManager(
            ReactiveClientRegistrationRepository registrations,
            ServerOAuth2AuthorizedClientRepository authorizedClients) {
        DefaultReactiveOAuth2AuthorizedClientManager manager =
                new DefaultReactiveOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(ReactiveOAuth2AuthorizedClientProviderBuilder.builder()
                .refreshToken()
                .build());
        return manager;
    }

    @Bean
    WebSessionIdResolver webSessionIdResolver(GatewayBffProperties properties) {
        CookieWebSessionIdResolver resolver = new CookieWebSessionIdResolver();
        resolver.setCookieName("VHGSESSION");
        resolver.addCookieInitializer(cookie -> cookie
                .path("/")
                .httpOnly(true)
                .secure(properties.secureCookie())
                .sameSite("Lax"));
        log.info("Configured BFF session cookie: HttpOnly=true Secure={} SameSite=Lax",
                properties.secureCookie());
        return resolver;
    }

    @Bean
    ServerCsrfTokenRepository csrfTokenRepository(GatewayBffProperties properties) {
        CookieServerCsrfTokenRepository repository = CookieServerCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie
                .secure(properties.secureCookie())
                .sameSite("Lax"));
        return repository;
    }

    private static String required(String value, String property) {
        if (!StringUtils.hasText(value)) {
            log.error("Startup aborted: missing required BFF setting {}", property);
            throw new IllegalStateException("Set " + property + ".");
        }
        return value.trim();
    }
}
