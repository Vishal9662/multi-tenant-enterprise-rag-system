package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.storage.s3")
public record S3StorageProperties(
        String endpoint,
        String region,
        String bucket,
        String accessKey,
        String secretKey) {

    public S3StorageProperties {
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("S3 region must be configured");
        }
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("S3 bucket must be configured");
        }
    }
}
