package com.contexthub.rag.dev;

import com.contexthub.rag.config.JwtProperties;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.StringUtils;

/**
 * Encoder for locally minted tokens. Only exists in the {@code dev} profile, and only when an
 * HS256 secret is configured — the same secret the services verify against.
 */
@Configuration
@Profile("dev")
public class DevTokenConfig {

    @Bean
    JwtEncoder devJwtEncoder(JwtProperties properties) {
        if (!StringUtils.hasText(properties.secret())) {
            throw new IllegalStateException("The dev token endpoint requires an HS256 secret: set "
                    + "contexthub.security.jwt.secret (CONTEXTHUB_JWT_SECRET).");
        }
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(
                properties.secret().getBytes(StandardCharsets.UTF_8)));
    }
}
