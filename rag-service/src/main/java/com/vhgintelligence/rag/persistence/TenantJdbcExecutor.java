package com.vhgintelligence.rag.persistence;

import com.vhgintelligence.rag.tenant.TenantId;
import java.util.Objects;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs JDBC work in a transaction with PostgreSQL's tenant RLS context established first.
 *
 * <p>The tenant is an explicit argument so callers cannot silently select a default tenant. The
 * transaction-local setting is applied through the same {@link JdbcTemplate} and transaction
 * manager used by the supplied work, ensuring it is bound to the connection used by that work.
 */
@Component
public class TenantJdbcExecutor {

    private static final Logger log = LoggerFactory.getLogger(TenantJdbcExecutor.class);
    private static final String SET_TENANT_SQL = "select set_config('app.tenant_id', ?, true)";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public TenantJdbcExecutor(JdbcTemplate jdbcTemplate,
                              PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Executes JDBC work in a new transaction after setting {@code app.tenant_id} locally.
     * The supplied operations participate in this transaction when they use the application's
     * configured datasource.
     */
    public <T> T execute(TenantId tenantId, Function<JdbcOperations, T> work) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(work, "work must not be null");

        try {
            T result = transactionTemplate.execute(status -> {
                jdbcTemplate.queryForObject(SET_TENANT_SQL, String.class, tenantId.toString());
                return work.apply(jdbcTemplate);
            });
            log.info("Tenant database transaction completed for tenant {}", tenantId);
            return result;
        } catch (RuntimeException ex) {
            log.error("Tenant database transaction failed for tenant {}", tenantId, ex);
            throw ex;
        }
    }
}
