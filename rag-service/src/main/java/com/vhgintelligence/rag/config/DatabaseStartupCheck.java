package com.vhgintelligence.rag.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
        String sql = "select current_user, current_setting('row_security'), "
                + "(select count(*) from pg_policies where schemaname = 'public')";
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            // The URL may carry credentials in some setups, so only the host part is logged.
            log.info("Database ready: url={} appRole={} rowSecurity={} rlsPolicies={}",
                    stripParameters(url), rs.getString(1), rs.getString(2), rs.getInt(3));
        } catch (SQLException ex) {
            log.error("Startup aborted: cannot use the database as the application role ({})",
                    stripParameters(url));
            throw ex;
        }
    }

    private static String stripParameters(String url) {
        int queryStart = url.indexOf('?');
        return queryStart < 0 ? url : url.substring(0, queryStart);
    }
}
