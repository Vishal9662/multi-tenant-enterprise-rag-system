package com.vhgintelligence.auth.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Auth-service settings. All credentials come from the environment; no fallback secrets exist.
 *
 * @param issuer          externally reachable issuer, used in tokens and OIDC discovery
 * @param signingKey      base64 PKCS#8 RSA private key, or a JSON RSA private JWK
 * @param signingKeyId    stable key id published in JWKS
 * @param clientId        confidential BFF/OAuth client id seeded at startup
 * @param clientSecret    secret for the seeded client (encoded before storage)
 * @param redirectUris    allowed authorization-code redirect URIs for the seeded client
 * @param serviceClientId client-credentials client id used by internal services (for example
 *                        rag-service tenant offboarding cleanup)
 * @param serviceClientSecret secret for the seeded service client (encoded before storage)
 * @param apiAudience     audience written to access tokens; resource services validate this value
 * @param accessTokenTtl  access token lifetime
 * @param refreshTokenTtl refresh token lifetime
 */
@ConfigurationProperties(prefix = "vhg.auth")
public record AuthProperties(
        String issuer,
        String signingKey,
        String signingKeyId,
        String clientId,
        String clientSecret,
        List<String> redirectUris,
        String serviceClientId,
        String serviceClientSecret,
        String apiAudience,
        Duration accessTokenTtl,
        Duration refreshTokenTtl) {
}
