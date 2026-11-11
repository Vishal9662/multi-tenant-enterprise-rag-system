package com.contexthub.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT verification settings for the edge. Mirrors the API's configuration so one set of
 * environment variables configures both services.
 *
 * @param jwkSetUri JWKS endpoint of the token issuer (preferred)
 * @param secret    HS256 secret, development profile only
 */
@ConfigurationProperties(prefix = "contexthub.security.jwt")
public record JwtProperties(String jwkSetUri, String secret) {
}
