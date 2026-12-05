package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.embedding")
public record EmbeddingProperties(String baseUrl, String apiKey, String model,
                                  int dimensions, String inputType) {
}
