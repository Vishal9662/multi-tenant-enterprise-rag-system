package com.vhgintelligence.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;

class JwtDecoderConfigTest {

    private final ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
            .withUserConfiguration(JwtDecoderConfig.class);

    @Test
    void failsFastWhenJwksIsConfiguredWithoutIssuerOrAudience() {
        runner.withPropertyValues("vhg.security.jwt.jwk-set-uri=https://issuer.test/.well-known/jwks.json")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure()
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("Set vhg.security.jwt.issuer and vhg.security.jwt.audience "
                                + "for JWKS token validation."));
    }

    @Test
    void allowsSecretOutsideDevWhenIssuerAndAudienceAreConfigured() {
        runner.withPropertyValues(
                        "vhg.security.jwt.secret=test-secret-0123456789",
                        "vhg.security.jwt.issuer=https://issuer.test",
                        "vhg.security.jwt.audience=vhg-intelligence-api")
                .run(context -> assertThat(context).hasNotFailed().hasBean("jwtDecoder"));
    }

    @Test
    void allowsSecretWithIssuerAudienceInDevProfile() {
        runner.withPropertyValues(
                        "spring.profiles.active=dev",
                        "vhg.security.jwt.secret=test-secret-0123456789",
                        "vhg.security.jwt.issuer=https://issuer.test",
                        "vhg.security.jwt.audience=vhg-intelligence-api")
                .run(context -> assertThat(context).hasNotFailed()
                        .hasBean("jwtDecoder"));
    }
}
