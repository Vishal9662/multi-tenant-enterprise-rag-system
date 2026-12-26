package com.vhgintelligence.rag.tenant;

import com.vhgintelligence.rag.config.AuthServiceClientProperties;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls auth-service with a client-credentials token ({@code internal.tenant-provisioning}) to
 * create tenant roles and invite the initial tenant administrator during onboarding. Raw
 * invitation tokens never cross this boundary: auth-service emails them directly.
 */
@Component
public class AuthServiceTenantIdentityProvisioningClient implements TenantIdentityProvisioningClient {

    static final String PROVISIONING_SCOPE = "internal.tenant-provisioning";

    private static final Logger log =
            LoggerFactory.getLogger(AuthServiceTenantIdentityProvisioningClient.class);

    private final JsonMapper jsonMapper;
    private final AuthServiceClientSupport support;

    public AuthServiceTenantIdentityProvisioningClient(JsonMapper jsonMapper,
                                                       AuthServiceClientProperties properties) {
        this.jsonMapper = jsonMapper;
        this.support = new AuthServiceClientSupport(jsonMapper, properties);
    }

    @Override
    public ProvisionResult provision(UUID tenantId, ProvisionRequest request) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (request == null) {
            throw new IllegalArgumentException("provision request is required");
        }
        URI uri = support.endpoint("/api/v1/auth/internal/tenants/" + tenantId + "/provision");
        String payload;
        try {
            payload = jsonMapper.writeValueAsString(request);
        } catch (JacksonException ex) {
            log.error("Could not serialize auth-service tenant provisioning request: tenantId={}", tenantId);
            throw new TenantIdentityProvisioningException(0,
                    "Could not serialize tenant provisioning request", ex);
        }
        try {
            log.info("Calling auth-service tenant provisioning: tenantId={} roleCount={} initialAdmin={}",
                    tenantId, request.roles() == null ? 0 : request.roles().size(),
                    request.initialAdmin() != null);
            AuthServiceClientSupport.HttpResult result = support.post(PROVISIONING_SCOPE, uri, payload);
            if (result.refreshed()) {
                log.warn("Auth-service provisioning token rejected; refreshed token and retried once: "
                        + "tenantId={}", tenantId);
            }
            int status = result.response().statusCode();
            if (status < 200 || status >= 300) {
                if (status >= 500) {
                    log.error("Auth-service tenant provisioning failed: tenantId={} status={}",
                            tenantId, status);
                } else {
                    log.warn("Auth-service rejected tenant provisioning: tenantId={} status={}",
                            tenantId, status);
                }
                throw new TenantIdentityProvisioningException(status,
                        "Auth-service tenant provisioning failed with status " + status);
            }
            JsonNode body = jsonMapper.readTree(result.response().body());
            int rolesCreated = body.path("rolesCreated").asInt(0);
            AdminResult admin = parseAdmin(body.path("initialAdmin"));
            log.info("Auth-service tenant provisioning completed: tenantId={} rolesCreated={} "
                            + "initialAdminStatus={} invitationId={}",
                    tenantId, rolesCreated, admin == null ? "NONE" : admin.status(),
                    admin == null ? null : admin.invitationId());
            return new ProvisionResult(rolesCreated, admin);
        } catch (TenantIdentityProvisioningException ex) {
            throw ex;
        } catch (IllegalStateException ex) {
            log.error("Auth-service tenant provisioning token acquisition failed: tenantId={} reason={}",
                    tenantId, ex.getMessage());
            throw new TenantIdentityProvisioningException(0,
                    "Auth-service tenant provisioning authentication failed", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("Auth-service tenant provisioning interrupted: tenantId={}", tenantId);
            throw new TenantIdentityProvisioningException(0,
                    "Auth-service tenant provisioning interrupted", ex);
        } catch (IOException | JacksonException ex) {
            log.error("Auth-service tenant provisioning request failed: tenantId={} reason={}",
                    tenantId, ex.getClass().getSimpleName());
            throw new TenantIdentityProvisioningException(0,
                    "Auth-service tenant provisioning request failed", ex);
        }
    }

    private static AdminResult parseAdmin(JsonNode admin) {
        if (admin == null || !admin.isObject()) {
            return null;
        }
        List<String> roles = new ArrayList<>();
        if (admin.path("roles").isArray()) {
            admin.path("roles").forEach(role -> {
                if (role.isString()) {
                    roles.add(role.asString());
                }
            });
        }
        return new AdminResult(
                optionalUuid(admin.path("invitationId")),
                optionalUuid(admin.path("userId")),
                admin.path("status").asString(""),
                List.copyOf(roles));
    }

    private static UUID optionalUuid(JsonNode node) {
        if (node == null || !node.isString() || node.asString().isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
