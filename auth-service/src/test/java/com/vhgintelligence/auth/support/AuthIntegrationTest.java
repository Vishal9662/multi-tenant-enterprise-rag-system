package com.vhgintelligence.auth.support;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.util.Base64;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Shared H2-backed context for auth-service integration tests (no Docker required). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MailTestConfig.class)
public abstract class AuthIntegrationTest {

    private static final String SIGNING_KEY = generateSigningKey();

    @LocalServerPort
    protected int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // H2's PostgreSQL mode + Flyway quoted-schema switching breaks check constraints on
        // user tables. Tests use the default PUBLIC schema; production still uses the auth schema
        // through PostgreSQL's currentSchema parameter.
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:vhgauth;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET SCHEMA PUBLIC");
        registry.add("spring.flyway.user", () -> "sa");
        registry.add("spring.flyway.password", () -> "");
        registry.add("spring.flyway.default-schema", () -> "PUBLIC");
        registry.add("spring.flyway.schemas", () -> "PUBLIC");
        registry.add("vhg.auth.issuer", () -> "http://localhost:8083");
        registry.add("vhg.auth.signing-key", () -> SIGNING_KEY);
        registry.add("vhg.auth.client-id", () -> "vhg-ui-test");
        registry.add("vhg.auth.client-secret", () -> "test-only-client-secret");
        registry.add("vhg.auth.service-client-id", () -> "vhg-internal-service-test");
        registry.add("vhg.auth.service-client-secret", () -> "test-only-service-secret");
        registry.add("vhg.auth.redirect-uris", () -> "http://localhost:4200/callback");
        registry.add("vhg.auth.invitation.from", () -> "invites@example.test");
        registry.add("vhg.auth.invitation.ttl", () -> "48h");
    }


    private static String generateSigningKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return Base64.getEncoder().encodeToString(((RSAPrivateKey) pair.getPrivate()).getEncoded());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
