package com.vhgintelligence.rag.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Proves at startup that the database is reachable *as the application role* and that row-level
 * security is actually active for it.
 *
 * <p>This is the cheap version of the ADR-0001 checkpoint: a misconfigured datasource that connects
 * as the owner would silently bypass every RLS policy, and nothing in a normal query would look
 * wrong. Failing here turns that into a startup error instead of a latent leak.
 */
@Component
class DatabaseStartupCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseStartupCheck.class);

    private final DataSource dataSource;
    private final Environment environment;

    DatabaseStartupCheck(DataSource dataSource, Environment environment) {
        this.dataSource = dataSource;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        String url = environment.getProperty("spring.datasource.url", "");
        // current_setting('row_security') is per session: "on" means policies are consulted.
        // The role attributes come from pg_roles so an owner/superuser cannot silently bypass RLS.
        String sql = "select r.rolname, current_setting('row_security'), "
                + "(select count(*) from pg_policies where schemaname = 'public'), "
                + "r.rolsuper, r.rolbypassrls "
                + "from pg_roles r where r.rolname = current_user";
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            if (!rs.next()) {
                fail(url, "application role is missing from pg_roles");
            }
            String role = rs.getString(1);
            String rowSecurity = rs.getString(2);
            int policies = rs.getInt(3);
            boolean superuser = rs.getBoolean(4);
            boolean bypassRls = rs.getBoolean(5);

            List<String> violations = new ArrayList<>();
            if (superuser) {
                violations.add("SUPERUSER privilege");
            }
            if (bypassRls) {
                violations.add("BYPASSRLS privilege");
            }
            if (!"on".equalsIgnoreCase(rowSecurity)) {
                violations.add("row_security=" + rowSecurity);
            }
            if (policies <= 0) {
                violations.add("no RLS policies in public schema");
            }
            if (!violations.isEmpty()) {
                fail(url, role + " has " + String.join(", ", violations));
            }

            // The URL may carry credentials in some setups, so only the host part is logged.
            log.info("Database ready: url={} appRole={} rowSecurity=on rlsPolicies={} "
                            + "rolSuper=false rolBypassRls=false",
                    stripParameters(url), role, policies);
        } catch (SQLException ex) {
            log.error("Startup aborted: cannot use the database as the application role ({})",
                    stripParameters(url));
            throw ex;
        }
    }

    private static void fail(String url, String reason) {
        // Never log the URL query string: it can contain credentials.
        log.error("Startup aborted: unsafe application role ({}) — {}", stripParameters(url), reason);
        throw new IllegalStateException("Unsafe application role: " + reason);
    }

    private static String stripParameters(String url) {
        int queryStart = url.indexOf('?');
        return queryStart < 0 ? url : url.substring(0, queryStart);
    }
}
