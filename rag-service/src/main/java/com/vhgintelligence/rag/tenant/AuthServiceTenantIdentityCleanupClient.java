package com.vhgintelligence.rag.tenant;

import com.vhgintelligence.rag.config.AuthServiceClientProperties;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls auth-service with a client-credentials token to purge a tenant's identity state during
 * terminal offboarding. The token is cached in memory until shortly before expiry; secrets and
 * tokens are never logged.
 */
@Component
public class AuthServiceTenantIdentityCleanupClient implements TenantIdentityCleanupClient {

    static final String CLEANUP_SCOPE = "internal.tenant-cleanup";

    private static final Logger log = LoggerFactory.getLogger(AuthServiceTenantIdentityCleanupClient.class);

    private final JsonMapper jsonMapper;
    private final AuthServiceClientSupport support;

    public AuthServiceTenantIdentityCleanupClient(JsonMapper jsonMapper,
                                                  AuthServiceClientProperties properties) {
        this.jsonMapper = jsonMapper;
        this.support = new AuthServiceClientSupport(jsonMapper, properties);
    }

    @Override
    public CleanupResult cleanup(UUID tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        URI uri = support.endpoint("/api/v1/auth/internal/tenants/" + tenantId + "/cleanup");
        try {
            log.info("Calling auth-service tenant cleanup: tenantId={}", tenantId);
            AuthServiceClientSupport.HttpResult result = support.post(CLEANUP_SCOPE, uri, null);
            if (result.refreshed()) {
                log.warn("Auth-service cleanup token rejected; refreshed token and retried once: tenantId={}",
                        tenantId);
            }
            int status = result.response().statusCode();
            if (status != 200) {
                log.error("Auth-service tenant cleanup failed: tenantId={} status={}", tenantId, status);
                throw new IllegalStateException("Auth-service tenant cleanup failed with status " + status);
            }
            JsonNode body = jsonMapper.readTree(result.response().body());
            CleanupResult cleanupResult = new CleanupResult(
                    body.path("membershipsRemoved").asInt(0),
                    body.path("invitationsRemoved").asInt(0),
                    body.path("rolesRemoved").asInt(0),
                    body.path("authorizationsRemoved").asInt(0),
                    body.path("consentsRemoved").asInt(0));
            log.info("Auth-service tenant cleanup completed: tenantId={} membershipsRemoved={} "
                            + "invitationsRemoved={} rolesRemoved={} authorizationsRemoved={} "
                            + "consentsRemoved={}",
                    tenantId, cleanupResult.membershipsRemoved(), cleanupResult.invitationsRemoved(),
                    cleanupResult.rolesRemoved(), cleanupResult.authorizationsRemoved(),
                    cleanupResult.consentsRemoved());
            return cleanupResult;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("Auth-service tenant cleanup interrupted: tenantId={}", tenantId);
            throw new IllegalStateException("Auth-service tenant cleanup interrupted", ex);
        } catch (IOException | JacksonException ex) {
            log.error("Auth-service tenant cleanup request failed: tenantId={} reason={}",
                    tenantId, ex.getClass().getSimpleName());
            throw new IllegalStateException("Auth-service tenant cleanup request failed", ex);
        }
    }
}
