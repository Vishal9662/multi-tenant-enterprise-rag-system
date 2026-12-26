package com.vhgintelligence.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

/**
 * Proves the D33 upgrade path from V12 to V13 against a real PostgreSQL database: legacy
 * role_id audiences are backfilled to canonical uppercase role_name values, duplicate canonical
 * grants collapse, and the V12 membership tables are dropped.
 */
@SpringBootTest(properties = "vhg.security.jwt.secret=" + DocumentAudienceMigrationIntegrationTest.SECRET)
class DocumentAudienceMigrationIntegrationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-migration-test-secret-0123456789";

    @Autowired
    private Environment environment;

    @Test
    void v13BackfillsCanonicalRoleNamesAndDropsV12MembershipTables() throws Exception {
        String flywayUrl = environment.getRequiredProperty("spring.flyway.url");
        String owner = environment.getRequiredProperty("spring.flyway.user");
        String password = environment.getRequiredProperty("spring.flyway.password");
        String database = "v13_migration_" + UUID.randomUUID().toString().replace("-", "");
        String adminUrl = flywayUrl.replaceFirst("/[^/?]+(\\?.*)?$", "/postgres$1");
        String databaseUrl = flywayUrl.replaceFirst("/[^/?]+(\\?.*)?$", "/" + database + "$1");

        try (Connection admin = DriverManager.getConnection(adminUrl, owner, password);
             Statement statement = admin.createStatement()) {
            statement.execute("create database " + database);
        }

        try (Connection connection = DriverManager.getConnection(databaseUrl, owner, password);
             Statement statement = connection.createStatement()) {
            statement.execute("create extension if not exists vector");
        }

        try {
            Flyway.configure().dataSource(databaseUrl, owner, password)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("12"))
                    .load().migrate();

            UUID tenantId = UUID.randomUUID();
            UUID documentId = UUID.randomUUID();
            UUID employeeRole = UUID.randomUUID();
            UUID employeeVariantRole = UUID.randomUUID();
            UUID managerRole = UUID.randomUUID();

            try (Connection connection = DriverManager.getConnection(databaseUrl, owner, password)) {
                try (PreparedStatement ps = connection.prepareStatement("""
                        insert into documents (id, tenant_id, filename, content_type, size_bytes, status)
                        values (?, ?, 'policy.pdf', 'application/pdf', 10, 'READY')
                        """)) {
                    ps.setObject(1, documentId);
                    ps.setObject(2, tenantId);
                    ps.executeUpdate();
                }
                for (UUID roleId : List.of(employeeRole, employeeVariantRole, managerRole)) {
                    String name = roleId.equals(employeeRole) ? "employee"
                            : roleId.equals(employeeVariantRole) ? "Employee" : "Manager";
                    try (PreparedStatement ps = connection.prepareStatement("""
                            insert into tenant_roles (id, tenant_id, name, description, created_at, updated_at)
                            values (?, ?, ?, 'legacy', now(), now())
                            """)) {
                        ps.setObject(1, roleId);
                        ps.setObject(2, tenantId);
                        ps.setString(3, name);
                        ps.executeUpdate();
                    }
                }
                for (UUID roleId : List.of(employeeRole, employeeVariantRole, managerRole)) {
                    try (PreparedStatement ps = connection.prepareStatement("""
                            insert into document_audience_roles
                                (tenant_id, document_id, role_id, created_at, created_by)
                            values (?, ?, ?, now(), 'test')
                            """)) {
                        ps.setObject(1, tenantId);
                        ps.setObject(2, documentId);
                        ps.setObject(3, roleId);
                        ps.executeUpdate();
                    }
                }
            }

            Flyway.configure().dataSource(databaseUrl, owner, password)
                    .locations("classpath:db/migration")
                    .load().migrate();

            try (Connection connection = DriverManager.getConnection(databaseUrl, owner, password);
                 PreparedStatement roles = connection.prepareStatement("""
                         select role_name from document_audience_roles
                          where tenant_id = ? and document_id = ?
                          order by role_name
                         """);
                 PreparedStatement v12Tables = connection.prepareStatement("""
                         select count(*) from information_schema.tables
                          where table_schema = 'public'
                            and table_name in ('tenant_roles', 'tenant_members', 'tenant_member_roles')
                         """);
                 PreparedStatement roleIdColumn = connection.prepareStatement("""
                         select count(*) from information_schema.columns
                          where table_schema = 'public'
                            and table_name = 'document_audience_roles'
                            and column_name = 'role_id'
                         """)) {
                roles.setObject(1, tenantId);
                roles.setObject(2, documentId);
                List<String> storedRoles = new ArrayList<>();
                try (ResultSet rs = roles.executeQuery()) {
                    while (rs.next()) {
                        storedRoles.add(rs.getString(1));
                    }
                }
                assertThat(storedRoles).containsExactly("EMPLOYEE", "MANAGER");

                try (ResultSet rs = v12Tables.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }
                try (ResultSet rs = roleIdColumn.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(adminUrl, owner, password);
                 Statement statement = admin.createStatement()) {
                statement.execute("drop database if exists " + database.toLowerCase(Locale.ROOT)
                        + " with (force)");
            }
        }
    }
}
