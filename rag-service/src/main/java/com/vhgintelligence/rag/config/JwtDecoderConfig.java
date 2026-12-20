package com.vhgintelligence.rag.config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.util.StringUtils;

/**
 * Builds the JWT decoder from configuration, failing fast when no trust anchor is configured.
 *
 * <p>Failing at startup is deliberate: a service that cannot verify tokens must not accept
 * requests, and a silent fallback would turn a config mistake into an authentication bypass.
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtDecoderConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtDecoderConfig.class);

    @Bean
    JwtDecoder jwtDecoder(JwtProperties properties,
                          org.springframework.core.env.Environment environment) {
        boolean devProfile = java.util.Arrays.asList(environment.getActiveProfiles()).contains("dev");
        if (StringUtils.hasText(properties.jwkSetUri())) {
            requireIssuerAndAudience(properties, "JWKS", devProfile);
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
            decoder.setJwtValidator(validator(properties));
            log.info("JWT decoder uses JWKS trust anchor: {} issuerConfigured={} audienceConfigured={}",
                    properties.jwkSetUri(), StringUtils.hasText(properties.issuer()),
                    StringUtils.hasText(properties.audience()));
            return decoder;
        }
        if (StringUtils.hasText(properties.secret())) {
            requireIssuerAndAudience(properties, "HS256 secret", devProfile);
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(secretKey(properties.secret())).build();
            decoder.setJwtValidator(validator(properties));
            if (devProfile) {
                log.warn("JWT decoder uses a shared HS256 secret (dev only). issuer={} audience={}",
                        properties.issuer(), properties.audience());
            } else {
                // Non-dev secret use is discouraged, but issuer/audience are still fail-closed.
                log.warn("JWT decoder uses a shared HS256 secret outside dev profile; configure JWKS for deployed environments. issuer={} audience={}",
                        properties.issuer(), properties.audience());
            }
            return decoder;
        }
        log.error("Startup aborted: no JWT trust anchor configured");
        throw new IllegalStateException("No JWT trust anchor configured. Set "
                + "vhg.security.jwt.jwk-set-uri (or VHG_JWT_JWK_SET_URI) for deployed "
                + "environments, or run with --spring.profiles.active=dev for a local HS256 secret.");
    }

    private static OAuth2TokenValidator<Jwt> validator(JwtProperties properties) {
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(JwtValidators.createDefault());
        validators.add(new JwtIssuerValidator(properties.issuer()));
        validators.add(new JwtClaimValidator<Object>("aud", aud -> {
            if (aud instanceof String value) {
                return properties.audience().equals(value);
            }
            if (aud instanceof Collection<?> values) {
                return values.contains(properties.audience());
            }
            return false;
        }));
        return new DelegatingOAuth2TokenValidator<>(validators);
    }

    private static void requireIssuerAndAudience(JwtProperties properties, String anchor, boolean devProfile) {
        if (StringUtils.hasText(properties.issuer()) && StringUtils.hasText(properties.audience())) {
            return;
        }
        String qualifier = devProfile ? " (dev profile)" : "";
        log.error("Startup aborted: JWT issuer/audience not configured for {}{}", anchor, qualifier);
        throw new IllegalStateException("Set vhg.security.jwt.issuer and vhg.security.jwt.audience "
                + "for " + anchor + " token validation.");
    }

    private static SecretKey secretKey(String secret) {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
