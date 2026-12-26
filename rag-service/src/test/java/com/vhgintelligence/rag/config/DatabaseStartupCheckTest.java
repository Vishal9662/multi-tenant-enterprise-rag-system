package com.vhgintelligence.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Unit coverage for the fail-closed RLS privilege gate; no live database required. */
class DatabaseStartupCheckTest {

    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final Statement statement = mock(Statement.class);
    private final ResultSet resultSet = mock(ResultSet.class);
    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("spring.datasource.url", "jdbc:postgresql://db:5432/vhg?password=do-not-log");

    private DatabaseStartupCheck check;

    @BeforeEach
    void setUp() throws Exception {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getString(1)).thenReturn("vhg_app");
        when(resultSet.getString(2)).thenReturn("on");
        when(resultSet.getInt(3)).thenReturn(12);
        when(resultSet.getBoolean(4)).thenReturn(false);
        when(resultSet.getBoolean(5)).thenReturn(false);
        check = new DatabaseStartupCheck(dataSource, environment);
    }

    @Test
    void acceptsNonPrivilegedRoleWithActiveRls() throws Exception {
        assertThatCode(() -> check.run(null)).doesNotThrowAnyException();
    }

    @Test
    void rejectsSuperuser() throws Exception {
        when(resultSet.getBoolean(4)).thenReturn(true);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUPERUSER");
    }

    @Test
    void rejectsBypassRls() throws Exception {
        when(resultSet.getBoolean(5)).thenReturn(true);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BYPASSRLS");
    }

    @Test
    void rejectsRowSecurityOff() throws Exception {
        when(resultSet.getString(2)).thenReturn("off");

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("row_security=off");
    }

    @Test
    void rejectsMissingRlsPolicies() throws Exception {
        when(resultSet.getInt(3)).thenReturn(0);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no RLS policies");
    }

    @Test
    void rejectsRoleMissingFromPgRoles() throws Exception {
        when(resultSet.next()).thenReturn(false);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing from pg_roles");
    }

    @Test
    void failureNeverExposesDatasourceCredentials() throws Exception {
        when(resultSet.getBoolean(4)).thenReturn(true);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(error -> assertThat(error.getMessage()).doesNotContain("do-not-log"));
    }
}
