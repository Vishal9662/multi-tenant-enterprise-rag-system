package com.vhgintelligence.rag.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** Verifies that the non-dev YAML binds JWT validation settings from env vars. */
class BaseApplicationYamlTest {

    private StandardEnvironment environment(Map<String, Object> variables) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("deployment-env", variables));
        environment.getPropertySources().addFirst(new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml")).get(0));
        return environment;
    }

    @Test
    void devProfileUsesAuthServiceJwksInsteadOfASharedSecret() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("deployment-env", Map.of()));
        environment.getPropertySources().addFirst(new YamlPropertySourceLoader()
                .load("application-dev", new ClassPathResource("application-dev.yml")).get(0));

        JwtProperties properties = Binder.get(environment)
                .bind("vhg.security.jwt", JwtProperties.class).orElseThrow(() -> new IllegalStateException("missing binding"));

        assertThat(properties.jwkSetUri()).isEqualTo("http://localhost:8083/oauth2/jwks");
        assertThat(properties.issuer()).isEqualTo("http://localhost:8083");
        assertThat(properties.audience()).isEqualTo("vhg-intelligence-api");
        assertThat(properties.secret()).isNullOrEmpty();
    }

    @Test
    void bindsJwtIssuerAndAudienceFromDeploymentEnvironment() throws IOException {
        StandardEnvironment environment = environment(Map.of(
                "VHG_JWT_ISSUER", "https://issuer.example.test",
                "VHG_JWT_AUDIENCE", "vhg-intelligence-api"));

        JwtProperties properties = Binder.get(environment)
                .bind("vhg.security.jwt", JwtProperties.class).orElseThrow(() -> new IllegalStateException("missing binding"));

        assertThat(properties.issuer()).isEqualTo("https://issuer.example.test");
        assertThat(properties.audience()).isEqualTo("vhg-intelligence-api");
    }

    @Test
    void leavesJwtValidationPropertiesEmptyWithoutDeploymentEnvironment() throws IOException {
        JwtProperties properties = Binder.get(environment(Map.of()))
                .bind("vhg.security.jwt", JwtProperties.class).orElseThrow(() -> new IllegalStateException("missing binding"));

        assertThat(properties.issuer()).isNullOrEmpty();
        assertThat(properties.audience()).isNullOrEmpty();
    }
}
