package com.contexthub.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT verification settings. Exactly one of the two sources must be configured:
 * a JWKS URI for deployed environments, or a shared secret for local development only.
 *
 * @param jwkSetUri JWKS endpoint of the token issuer (preferred)
 * @param secret    HS256 secret, development profile only (never a deployed credential)
 */
@ConfigurationProperties(prefix = "contexthub.security.jwt")
public record JwtProperties(String jwkSetUri, String secret) {
}
