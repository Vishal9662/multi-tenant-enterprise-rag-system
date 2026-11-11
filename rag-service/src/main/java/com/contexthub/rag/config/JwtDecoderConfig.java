package com.contexthub.rag.config;

import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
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
    JwtDecoder jwtDecoder(JwtProperties properties) {
        if (StringUtils.hasText(properties.jwkSetUri())) {
            // The URI is logged, never the key material.
            log.info("JWT decoder uses JWKS trust anchor: {}", properties.jwkSetUri());
            return NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        }
        if (StringUtils.hasText(properties.secret())) {
            // Never log the secret itself, only that it is present.
            log.warn("JWT decoder uses a shared HS256 secret. This is intended for local "
                    + "development only; deployed environments must configure a JWKS URI.");
            return NimbusJwtDecoder.withSecretKey(secretKey(properties.secret())).build();
        }
        log.error("Startup aborted: no JWT trust anchor configured");
        throw new IllegalStateException("No JWT trust anchor configured. Set "
                + "contexthub.security.jwt.jwk-set-uri (or CONTEXTHUB_JWT_JWK_SET_URI) for deployed "
                + "environments, or run with --spring.profiles.active=dev for a local HS256 secret.");
    }

    private static SecretKey secretKey(String secret) {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
