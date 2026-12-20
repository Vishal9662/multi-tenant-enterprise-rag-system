package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT verification settings. Exactly one trust anchor must be configured: a JWKS URI for deployed
 * environments, or a shared secret for local development only.
 *
 * @param jwkSetUri JWKS endpoint of the token issuer (preferred)
 * @param secret    HS256 secret, development profile only (never a deployed credential)
 * @param issuer    expected {@code iss} claim; required when validating tokens
 * @param audience  expected {@code aud} value; required when validating tokens
 */
@ConfigurationProperties(prefix = "vhg.security.jwt")
public record JwtProperties(String jwkSetUri, String secret, String issuer, String audience) {
}
