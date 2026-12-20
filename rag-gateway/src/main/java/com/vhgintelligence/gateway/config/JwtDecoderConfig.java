package com.vhgintelligence.gateway.config;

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
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.util.StringUtils;

/**
 * Reactive JWT decoder for the gateway. Fails fast when no trust anchor is configured: an edge
 * that cannot verify tokens must not start, because it would either accept or reject everything.
 *
 * <p>The API uses the servlet {@code JwtDecoder}; the gateway is reactive, so it needs the
 * {@code ReactiveJwtDecoder} variant. Both read the same configuration properties.
 */
@Configuration
@EnableConfigurationProperties({JwtProperties.class, AdminSecurityProperties.class, GatewayCorsProperties.class})
public class JwtDecoderConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtDecoderConfig.class);

    @Bean
    ReactiveJwtDecoder jwtDecoder(JwtProperties properties,
                                  org.springframework.core.env.Environment environment) {
        boolean devProfile = java.util.Arrays.asList(environment.getActiveProfiles()).contains("dev");
        if (StringUtils.hasText(properties.jwkSetUri())) {
            requireIssuerAndAudience(properties, "JWKS", devProfile);
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
            decoder.setJwtValidator(validator(properties));
            log.info("Gateway JWT decoder uses JWKS trust anchor: {} issuerConfigured={} audienceConfigured={}",
                    properties.jwkSetUri(), StringUtils.hasText(properties.issuer()),
                    StringUtils.hasText(properties.audience()));
            return decoder;
        }
        if (StringUtils.hasText(properties.secret())) {
            requireIssuerAndAudience(properties, "HS256 secret", devProfile);
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withSecretKey(secretKey(properties.secret())).build();
            decoder.setJwtValidator(validator(properties));
            if (devProfile) {
                log.warn("Gateway JWT decoder uses a shared HS256 secret (dev only). issuer={} audience={}",
                        properties.issuer(), properties.audience());
            } else {
                log.warn("Gateway JWT decoder uses a shared HS256 secret outside dev profile; configure JWKS for deployed environments. issuer={} audience={}",
                        properties.issuer(), properties.audience());
            }
            return decoder;
        }
        log.error("Startup aborted: no JWT trust anchor configured at the edge");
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
