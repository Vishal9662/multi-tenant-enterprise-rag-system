package com.vhgintelligence.rag.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Service-to-service credentials used by rag-service to call auth-service internal endpoints.
 * Values come from the environment in deployments; nothing has a production fallback.
 */
@ConfigurationProperties(prefix = "vhg.auth-service")
public record AuthServiceClientProperties(String baseUrl, String clientId, String clientSecret) {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceClientProperties.class);

    public AuthServiceClientProperties {
        require(baseUrl, "VHG_AUTH_SERVICE_URL", "vhg.auth-service.base-url");
        require(clientId, "VHG_AUTH_SERVICE_CLIENT_ID", "vhg.auth-service.client-id");
        require(clientSecret, "VHG_AUTH_SERVICE_CLIENT_SECRET", "vhg.auth-service.client-secret");
        log.info("Configured auth-service client: baseUrl={} clientId={}", trimSlash(baseUrl), clientId);
    }

    public String normalizedBaseUrl() {
        return trimSlash(baseUrl);
    }

    private static void require(String value, String env, String property) {
        if (value == null || value.isBlank()) {
            log.error("Startup aborted: missing auth-service client configuration {}", env);
            throw new IllegalStateException("Set " + env + " (" + property + ").");
        }
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
