package com.vhgintelligence.gateway.config;

import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
@EnableConfigurationProperties({JwtProperties.class, AdminSecurityProperties.class})
public class JwtDecoderConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtDecoderConfig.class);

    @Bean
    ReactiveJwtDecoder jwtDecoder(JwtProperties properties) {
        if (StringUtils.hasText(properties.jwkSetUri())) {
            // The URI is logged, never the key material.
            log.info("Gateway JWT decoder uses JWKS trust anchor: {}", properties.jwkSetUri());
            return NimbusReactiveJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        }
        if (StringUtils.hasText(properties.secret())) {
            // Never log the secret itself, only that it is present.
            log.warn("Gateway JWT decoder uses a shared HS256 secret. This is intended for local "
                    + "development only; deployed environments must configure a JWKS URI.");
            return NimbusReactiveJwtDecoder.withSecretKey(secretKey(properties.secret())).build();
        }
        log.error("Startup aborted: no JWT trust anchor configured at the edge");
        throw new IllegalStateException("No JWT trust anchor configured. Set "
                + "vhg.security.jwt.jwk-set-uri (or VHG_JWT_JWK_SET_URI) for deployed "
                + "environments, or run with --spring.profiles.active=dev for a local HS256 secret.");
    }

    private static SecretKey secretKey(String secret) {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
