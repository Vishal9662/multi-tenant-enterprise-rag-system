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
        int dimensions,
        String inputType) {
}
