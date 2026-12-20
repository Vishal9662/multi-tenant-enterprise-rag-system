package com.vhgintelligence.rag.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Proves the isolation guarantee from ADR-0001 with the application's own credentials: a forgotten
 * {@code where tenant_id = ?} returns zero rows instead of another tenant's data.
 *
 * <p>Every statement here runs as {@code vhg_app} (the connection Spring gives the service), never
 * as the table owner. That is what makes the test meaningful — the owner would bypass RLS and the
 * suite would pass even with no policies at all.
 */
@SpringBootTest(properties = {
        "vhg.security.jwt.secret=" + DocumentTenantIsolationTest.SECRET,
        "vhg.security.jwt.issuer=https://issuer.test",
        "vhg.security.jwt.audience=vhg-intelligence-api"})
class DocumentTenantIsolationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-isolation-test-secret-0123456789";

    @Autowired
    private DataSource dataSource;

    @Test
    void seesOnlyItsOwnDocuments() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        insertDocument(tenantA, "a-policy.pdf");
        insertDocument(tenantB, "b-policy.pdf");

        assertThat(countVisibleDocuments(tenantA)).isEqualTo(1);
        assertThat(countVisibleDocuments(tenantB)).isEqualTo(1);
        assertThat(filenames(tenantA)).containsExactly("a-policy.pdf");
    }

    @Test
    void failsClosedWhenNoTenantContextIsSet() throws SQLException {
        insertDocument(UUID.randomUUID(), "orphan.pdf");

        try (Connection connection = dataSource.getConnection()) {
            assertThat(countDocuments(connection))
                    .as("no app.tenant_id must mean no rows, never all rows")
                    .isZero();
        }
    }

    @Test
    void cannotInsertADocumentForAnotherTenant() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();

        assertThatThrownBy(() -> insertDocument(tenantB, "smuggled.pdf", tenantA))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("row-level security");
    }

    @Test
    void cannotUpdateOrDeleteAnotherTenantsDocument() throws SQLException {
        UUID owner = UUID.randomUUID();
        UUID attacker = UUID.randomUUID();
        UUID documentId = insertDocument(owner, "confidential.pdf");

        int updated = executeAsTenant(attacker,
                "update documents set filename = 'stolen.pdf' where id = ?", documentId);
        int deleted = executeAsTenant(attacker, "delete from documents where id = ?", documentId);

        assertThat(updated).as("an UPDATE must not reach another tenant's row").isZero();
        assertThat(deleted).as("a DELETE must not reach another tenant's row").isZero();
        assertThat(filenames(owner)).containsExactly("confidential.pdf");
    }

    @Test
    void cannotSwitchIsolationOff() {
        assertThatThrownBy(() -> {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("alter table documents disable row level security");
            }
        })
                .as("the application role must not own the table, so it cannot disable RLS")
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("must be owner");
    }

    @Test
    void tenantContextDoesNotSurviveTheTransaction() throws SQLException {
        UUID tenant = UUID.randomUUID();
        insertDocument(tenant, "scoped.pdf");

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            setTenant(connection, tenant);
            int insideTransaction = countDocuments(connection);
            connection.commit();

            connection.setAutoCommit(false);
            int nextTransaction = countDocuments(connection);
            connection.rollback();

            assertThat(insideTransaction).isEqualTo(1);
            assertThat(nextTransaction)
                    .as("SET LOCAL must not leak onto the next transaction of a pooled connection")
                    .isZero();
        }
    }

    @Test
    void everyTenantOwnedTableEnforcesRowLevelSecurity() throws SQLException {
        List<TenantTable> tables = tenantOwnedTables();

        assertThat(tables).as("the check must not pass vacuously").isNotEmpty();
        assertThat(tables).extracting(TenantTable::name).contains("documents");
        assertThat(tables).allSatisfy(table -> {
            assertThat(table.rowSecurity()).as("%s must enable RLS", table.name()).isTrue();
            assertThat(table.forced()).as("%s must force RLS on its owner", table.name()).isTrue();
            assertThat(table.policies())
                    .as("%s needs select/insert/update/delete policies", table.name())
                    .isGreaterThanOrEqualTo(4);
        });
    }

    private UUID insertDocument(UUID tenant, String filename) throws SQLException {
        return insertDocument(tenant, filename, tenant);
    }

    /** Separate row tenant and context tenant let the test attempt a cross-tenant write. */
    private UUID insertDocument(UUID rowTenant, String filename, UUID contextTenant)
            throws SQLException {
        UUID documentId = UUID.randomUUID();
        executeAsTenant(contextTenant,
                "insert into documents (id, tenant_id, filename, content_type, size_bytes, status)"
                        + " values (?, ?, ?, ?, ?, ?)",
                documentId, rowTenant, filename, "application/pdf", 1024L, "PENDING");
        return documentId;
    }

    private int countVisibleDocuments(UUID tenant) throws SQLException {
        return withTenant(tenant, this::countDocuments);
    }

    private List<String> filenames(UUID tenant) throws SQLException {
        return withTenant(tenant, connection -> {
            List<String> names = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "select filename from documents order by filename");
                 ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
            return names;
        });
    }

    private int executeAsTenant(UUID tenant, String sql, Object... parameters) throws SQLException {
        return withTenant(tenant, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    statement.setObject(i + 1, parameters[i]);
                }
                boolean hasResultSet = statement.execute();
                return hasResultSet ? firstInt(statement) : statement.getUpdateCount();
            }
        });
    }

    private int countDocuments(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("select count(*) from documents")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private List<TenantTable> tenantOwnedTables() throws SQLException {
        String sql = """
                select c.relname,
                       c.relrowsecurity,
                       c.relforcerowsecurity,
                       (select count(*) from pg_policies p
                         where p.schemaname = 'public' and p.tablename = c.relname) as policies
                  from pg_class c
                  join pg_namespace n on n.oid = c.relnamespace
                 where n.nspname = 'public'
                   and c.relkind = 'r'
                   -- Control-plane audit rows carry tenant_id as a reference but are global
                   -- platform data, not tenant-owned content; they intentionally have no RLS.
                   and c.relname <> 'tenant_audit_events'
                   and exists (select 1 from information_schema.columns col
                                where col.table_schema = 'public'
                                  and col.table_name = c.relname
                                  and col.column_name = 'tenant_id')
                 order by c.relname
                """;
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            List<TenantTable> tables = new ArrayList<>();
            while (rs.next()) {
                tables.add(new TenantTable(
                        rs.getString(1), rs.getBoolean(2), rs.getBoolean(3), rs.getInt(4)));
            }
            return tables;
        }
    }

    private <T> T withTenant(UUID tenant, SqlWork<T> work) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            setTenant(connection, tenant);
            T result = work.run(connection);
            connection.commit();
            return result;
        }
    }

    /**
     * {@code SET LOCAL app.tenant_id = '<uuid>'} cannot be parameterised, so the value is
     * concatenated. Safe here: a JDK UUID only contains hex digits and dashes.
     */
    private static void setTenant(Connection connection, UUID tenant) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("set local app.tenant_id = '" + tenant + "'");
        }
    }

    private static int firstInt(Statement statement) throws SQLException {
        try (ResultSet rs = statement.getResultSet()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private record TenantTable(String name, boolean rowSecurity, boolean forced, int policies) {
    }
}
