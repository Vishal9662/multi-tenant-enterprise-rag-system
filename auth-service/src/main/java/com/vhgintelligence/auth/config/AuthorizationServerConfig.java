package com.vhgintelligence.auth.config;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.util.StringUtils;

/** JDBC-backed OAuth2/OIDC state and the single confidential client seeded from configuration. */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class AuthorizationServerConfig {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationServerConfig.class);

    @Bean
    RegisteredClientRepository registeredClientRepository(JdbcTemplate jdbcTemplate,
                                                          PasswordEncoder passwordEncoder,
                                                          AuthProperties properties) {
        JdbcRegisteredClientRepository repository = new JdbcRegisteredClientRepository(jdbcTemplate);
        if (!StringUtils.hasText(properties.clientId()) || !StringUtils.hasText(properties.clientSecret())) {
            log.error("Startup aborted: no OAuth client configured");
            throw new IllegalStateException("Set vhg.auth.client-id and vhg.auth.client-secret.");
        }
        if (repository.findByClientId(properties.clientId()) == null) {
            RegisteredClient client = RegisteredClient.withId(UUID.randomUUID().toString())
                    .clientId(properties.clientId())
                    .clientSecret(passwordEncoder.encode(properties.clientSecret()))
                    .clientName("VHG web client")
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                    .redirectUris(uris -> uris.addAll(properties.redirectUris()))
                    .scopes(scopes -> {
                        scopes.add(OidcScopes.OPENID);
                        scopes.add(OidcScopes.PROFILE);
                        scopes.add("vhg-api");
                    })
                    .clientSettings(ClientSettings.builder().requireAuthorizationConsent(false).build())
                    .tokenSettings(TokenSettings.builder()
                            .accessTokenTimeToLive(ttl(properties.accessTokenTtl(), Duration.ofMinutes(15)))
                            .refreshTokenTimeToLive(ttl(properties.refreshTokenTtl(), Duration.ofHours(8)))
                            .reuseRefreshTokens(false)
                            .build())
                    .build();
            repository.save(client);
            log.info("Seeded OAuth client: clientId={} redirectUris={}",
                    client.getClientId(), client.getRedirectUris().size());
        } else {
            log.info("OAuth client already present: clientId={}", properties.clientId());
        }
        return repository;
    }

    @Bean
    OAuth2AuthorizationService authorizationService(JdbcTemplate jdbcTemplate,
                                                    RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository);
    }

    @Bean
    OAuth2AuthorizationConsentService authorizationConsentService(JdbcTemplate jdbcTemplate,
                                                                  RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationConsentService(jdbcTemplate, registeredClientRepository);
    }

    @Bean
    AuthorizationServerSettings authorizationServerSettings(AuthProperties properties) {
        if (!StringUtils.hasText(properties.issuer())) {
            log.error("Startup aborted: no auth issuer configured");
            throw new IllegalStateException("Set vhg.auth.issuer (VHG_AUTH_ISSUER).");
        }
        log.info("Authorization server issuer configured: {}", properties.issuer());
        return AuthorizationServerSettings.builder().issuer(properties.issuer()).build();
    }

    private static Duration ttl(Duration configured, Duration fallback) {
        return configured == null ? fallback : configured;
    }
}
