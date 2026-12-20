package com.vhgintelligence.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.bff")
public record GatewayBffProperties(
        String issuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        boolean secureCookie,
        String uiBaseUrl) {
}
