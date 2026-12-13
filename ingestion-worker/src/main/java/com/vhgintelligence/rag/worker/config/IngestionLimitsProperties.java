package com.vhgintelligence.rag.worker.config;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.ingestion.limits")
public record IngestionLimitsProperties(long maxFileSizeBytes, int maxExtractedCharacters,
                                        int maxChunksPerDocument, long parserTimeoutMillis,
                                        Set<String> supportedContentTypes) {

    public IngestionLimitsProperties {
        if (maxFileSizeBytes < 1 || maxExtractedCharacters < 1
                || maxExtractedCharacters == Integer.MAX_VALUE || maxChunksPerDocument < 1
                || parserTimeoutMillis < 1) {
            throw new IllegalArgumentException("Ingestion size limits must be positive");
        }
        supportedContentTypes = supportedContentTypes == null ? Set.of()
                : supportedContentTypes.stream().map(String::toLowerCase)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (supportedContentTypes.isEmpty()) {
            throw new IllegalArgumentException("At least one supported content type is required");
        }
    }
}
