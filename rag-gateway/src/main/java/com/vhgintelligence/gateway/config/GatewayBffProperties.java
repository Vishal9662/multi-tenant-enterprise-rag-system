package com.vhgintelligence.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.bff")
public record GatewayBffProperties(
        /** External issuer used for browser redirects and OIDC issuer validation. */
        String issuer,
        /** Internal issuer used for token/userinfo/JWKS calls; falls back to {@code issuer}. */
        String backchannelIssuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        boolean secureCookie,
        String uiBaseUrl) {
}
