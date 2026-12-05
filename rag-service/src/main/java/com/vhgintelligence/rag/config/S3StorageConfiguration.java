package com.vhgintelligence.rag.config;

import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration
@EnableConfigurationProperties(S3StorageProperties.class)
public class S3StorageConfiguration {

    private static final Logger log = LoggerFactory.getLogger(S3StorageConfiguration.class);

    @Bean
    S3Client s3Client(S3StorageProperties properties) {
        AwsCredentialsProvider credentialsProvider = credentialsProvider(properties);
        var builder = S3Client.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentialsProvider)
                .forcePathStyle(true);

        if (properties.endpoint() != null && !properties.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpoint()));
        }
        log.info("Configuring S3-compatible document storage: endpoint={} bucket={}",
                displayEndpoint(properties.endpoint()),
                properties.bucket());
        return builder.build();
    }

    private static AwsCredentialsProvider credentialsProvider(S3StorageProperties properties) {
        boolean accessKeyConfigured = properties.accessKey() != null && !properties.accessKey().isBlank();
        boolean secretKeyConfigured = properties.secretKey() != null && !properties.secretKey().isBlank();
        if (accessKeyConfigured != secretKeyConfigured) {
            throw new IllegalStateException("Both S3 access key and secret key must be configured together");
        }
        if (!accessKeyConfigured) {
            return DefaultCredentialsProvider.builder().build();
        }
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
    }

    private static String displayEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return "AWS default";
        }
        URI uri = URI.create(endpoint);
        if (uri.getScheme() == null || uri.getHost() == null) {
            return "custom endpoint";
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        return scheme + "://" + uri.getHost()
                + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
    }
}
