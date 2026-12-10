package com.vhgintelligence.rag.tenant;

import com.vhgintelligence.rag.persistence.TenantRepository;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The request-path authority for tenant registration and lifecycle state.
 *
 * <p>There is deliberately no in-memory cache in the first production implementation. A primary-key
 * lookup is cheap, and a cache without correct multi-instance invalidation would make suspension
 * ineffective or fail open after a database outage. Lookup errors therefore fail closed.
 */
@Component
public class TenantRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantRegistry.class);

    private final JdbcTemplate jdbcTemplate;
    private final TenantRepository tenantRepository;

    public TenantRegistry(JdbcTemplate jdbcTemplate, TenantRepository tenantRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantRepository = tenantRepository;
    }

    public TenantRecord requireActive(TenantId tenantId) {
        Optional<TenantRecord> tenant;
        try {
            tenant = tenantRepository.findById(jdbcTemplate, tenantId.value());
        } catch (DataAccessException ex) {
            log.error("Tenant registry lookup failed: tenantId={}", tenantId, ex);
            throw new TenantRegistryUnavailableException(ex);
        }
        if (tenant.isEmpty()) {
            log.warn("Rejected request for unregistered tenant: tenantId={}", tenantId);
            throw new UnknownTenantException(tenantId);
        }
        TenantRecord record = tenant.get();
        if (!record.status().allowsRequests()) {
            log.warn("Rejected request for inactive tenant: tenantId={} status={}",
                    tenantId, record.status());
            throw new InactiveTenantException(tenantId, record.status());
        }
        return record;
    }
}
