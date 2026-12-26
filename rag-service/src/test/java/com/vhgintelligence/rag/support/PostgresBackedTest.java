package com.vhgintelligence.rag.support;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * One PostgreSQL container (pgvector) shared by every integration test in the JVM.
 *
 * <p>The container is bootstrapped with the same script {@code docker-compose.yml} uses, so tests
 * exercise the real privilege split from ADR-0001 rather than a simplified copy: Flyway migrates as
 * {@code vhg_owner}, the application connects as {@code vhg_app} (no DDL, no BYPASSRLS). A test that
 * quietly ran as the owner would prove nothing about row-level security.
 *
 * <p>Requires Docker; the full suite therefore needs a container runtime.
 */
public abstract class PostgresBackedTest {

    static final String OWNER = "vhg_owner";
    static final String OWNER_PASSWORD = "vhg-test-owner-password";
    static final String APP = "vhg_app";
    static final String APP_PASSWORD = "vhg-test-app-password";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("pgvector/pgvector:pg17")
                    .withDatabaseName("vhg")
                    .withUsername(OWNER)
                    .withPassword(OWNER_PASSWORD)
                    .withEnv("VHG_APP_ROLE", APP)
                    .withEnv("VHG_APP_PASSWORD", APP_PASSWORD)
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(rolesScript(), 0755),
                            "/docker-entrypoint-initdb.d/01-roles.sh");

    static {
        POSTGRES.start();
    }

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    /** Registers an ACTIVE tenant so request-path tests can pass tenant enforcement. */
    protected UUID registerTenant() {
        return registerTenant("test-" + UUID.randomUUID());
    }

    protected UUID registerTenant(String slug) {
        UUID tenantId = UUID.randomUUID();
        jdbcTemplate.update("""
                insert into tenants (id, slug, name, status, version, created_by, updated_by)
                values (?, ?, ?, 'ACTIVE', 0, 'test-suite', 'test-suite')
                """, tenantId, slug, "Test tenant " + tenantId);
        return tenantId;
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> APP);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        // Migrations run through a separate, privileged identity (ADR-0001).
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", () -> OWNER);
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
        // JWT validation is fail-closed outside dev; tests issue HS256 tokens with these values.
        registry.add("vhg.security.jwt.issuer", () -> "https://issuer.test");
        registry.add("vhg.security.jwt.audience", () -> "vhg-intelligence-api");
        // Auth-service cleanup client settings; tests that exercise offboarding mock the client.
        registry.add("vhg.auth-service.base-url", () -> "http://localhost:18083");
        registry.add("vhg.auth-service.client-id", () -> "vhg-internal-service-test");
        registry.add("vhg.auth-service.client-secret", () -> "test-only-service-secret");
    }

    /**
     * Locates the repository's role bootstrap script by walking up from the working directory, so
     * the test runs the canonical file instead of a duplicate that can drift.
     */
    private static String rolesScript() {
        Path relative = Paths.get("docker", "postgres", "init", "01-roles.sh");
        Path directory = Paths.get("").toAbsolutePath();
        while (directory != null) {
            Path candidate = directory.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate.toString();
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("Could not locate " + relative
                + " above " + Paths.get("").toAbsolutePath()
                + "; run the tests from inside the repository");
    }
}
