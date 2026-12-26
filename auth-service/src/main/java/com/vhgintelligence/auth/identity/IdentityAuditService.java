package com.vhgintelligence.auth.identity;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Append-only identity events. Failure events are written outside a rolled-back request. */
@Service
public class IdentityAuditService {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate detached;

    public IdentityAuditService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.detached = new TransactionTemplate(transactionManager);
        this.detached.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void record(String eventType, UUID tenantId, UUID invitationId, UUID userId,
                       UUID actorUserId, String reason) {
        jdbc.update("insert into identity_audit_events "
                        + "(id,event_type,tenant_id,invitation_id,user_id,actor_user_id,reason,created_at) "
                        + "values (?,?,?,?,?,?,?,now())",
                UUID.randomUUID(), eventType, tenantId, invitationId, userId, actorUserId, reason);
    }

    public void recordRole(String eventType, UUID tenantId, UUID roleId, UUID actorUserId) {
        jdbc.update("insert into identity_audit_events "
                        + "(id,event_type,tenant_id,role_id,actor_user_id,created_at) "
                        + "values (?,?,?,?,?,now())",
                UUID.randomUUID(), eventType, tenantId, roleId, actorUserId);
    }

    public void recordFailure(String eventType, UUID tenantId, UUID invitationId, String reason) {
        detached.execute(status -> {
            record(eventType, tenantId, invitationId, null, null, reason);
            return null;
        });
    }
}
