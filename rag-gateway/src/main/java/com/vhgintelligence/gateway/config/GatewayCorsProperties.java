package com.vhgintelligence.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Browser CORS settings for the SPA. Defaults deny cross-origin browser calls; configure allowed
 * origins explicitly (dev profile enables the local Angular origin).
 */
@ConfigurationProperties(prefix = "vhg.security.cors")
public record GatewayCorsProperties(
        List<String> allowedOrigins,
        List<String> allowedMethods,
        List<String> allowedHeaders,
        boolean allowCredentials,
        long maxAge) {

    public GatewayCorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        allowedMethods = allowedMethods == null
                ? List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                : List.copyOf(allowedMethods);
        allowedHeaders = allowedHeaders == null
                ? List.of("Authorization", "Content-Type", "Accept", "X-XSRF-TOKEN")
                : List.copyOf(allowedHeaders);
        if (maxAge <= 0) {
            maxAge = 3600;
        }
    }
}
