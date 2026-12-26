package com.vhgintelligence.auth.config;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;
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

/** JDBC-backed OAuth2/OIDC state and seeded confidential clients from configuration. */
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
        seedClient(repository, passwordEncoder, properties.clientId(), properties.clientSecret(),
                "VHG web client", builder -> builder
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
                                .build()));
        if (!StringUtils.hasText(properties.serviceClientId())
                || !StringUtils.hasText(properties.serviceClientSecret())) {
            log.error("Startup aborted: no internal service OAuth client configured");
            throw new IllegalStateException("Set vhg.auth.service-client-id and vhg.auth.service-client-secret.");
        }
        seedClient(repository, passwordEncoder, properties.serviceClientId(), properties.serviceClientSecret(),
                "VHG internal service client", builder -> builder
                        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                        .scopes(scopes -> {
                            scopes.add(AuthApiAccess.INTERNAL_CLEANUP_SCOPE);
                            scopes.add(AuthApiAccess.INTERNAL_PROVISIONING_SCOPE);
                        })
                        .clientSettings(ClientSettings.builder().requireAuthorizationConsent(false).build())
                        .tokenSettings(TokenSettings.builder()
                                .accessTokenTimeToLive(Duration.ofMinutes(5))
                                .build()));
        return repository;
    }

    /**
     * Seeds a confidential client once, and reconciles the scopes of an already-seeded client when
     * a new release adds an internal scope. Other client settings and the stored secret are kept.
     */
    static void seedClient(JdbcRegisteredClientRepository repository,
                           PasswordEncoder passwordEncoder,
                           String clientId,
                           String clientSecret,
                           String clientName,
                           Consumer<RegisteredClient.Builder> customizer) {
        RegisteredClient existing = repository.findByClientId(clientId);
        RegisteredClient.Builder builder = RegisteredClient
                .withId(existing == null ? UUID.randomUUID().toString() : existing.getId())
                .clientId(clientId)
                .clientName(clientName)
                .clientSecret(existing == null ? passwordEncoder.encode(clientSecret) : existing.getClientSecret());
        if (existing != null && existing.getClientIdIssuedAt() != null) {
            builder.clientIdIssuedAt(existing.getClientIdIssuedAt());
        }
        customizer.accept(builder);
        RegisteredClient desired = builder.build();
        if (existing == null) {
            repository.save(desired);
            log.info("Seeded OAuth client: clientId={} grantTypes={} scopes={}",
                    clientId, desired.getAuthorizationGrantTypes(), desired.getScopes());
            return;
        }
        if (existing.getScopes().containsAll(desired.getScopes())) {
            log.info("OAuth client already present: clientId={}", clientId);
            return;
        }
        RegisteredClient updated = RegisteredClient.from(existing)
                .scopes(scopes -> {
                    scopes.clear();
                    scopes.addAll(desired.getScopes());
                })
                .build();
        repository.save(updated);
        log.info("Updated OAuth client scopes: clientId={} scopes={}", clientId, updated.getScopes());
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
