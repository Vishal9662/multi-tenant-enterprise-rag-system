package com.vhgintelligence.rag.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Provider-neutral embedding settings. {@code provider} selects the implementation;
 * the API key comes from the environment and is never logged.
 */
@ConfigurationProperties(prefix = "vhg.embedding")
public record EmbeddingProperties(
        String provider,
        String baseUrl,
        String apiKey,
        String model,
        String version,
        int dimensions,
        String inputType,
        int batchSize,
        int maxBatchCharacters,
        int maxConcurrentRequests,
        double maxRequestsPerSecond,
        int maxAttempts,
        int circuitBreakerFailureThreshold,
        long circuitBreakerOpenMillis,
        long requestTimeoutMillis) {

    public EmbeddingProperties {
        if (dimensions < 1 || batchSize < 1 || maxBatchCharacters < 1 || maxConcurrentRequests < 1
                || maxRequestsPerSecond <= 0 || maxAttempts < 1
                || circuitBreakerFailureThreshold < 1 || circuitBreakerOpenMillis < 1
                || requestTimeoutMillis < 1) {
            throw new IllegalArgumentException("Embedding resilience settings must be positive");
        }
    }
}
