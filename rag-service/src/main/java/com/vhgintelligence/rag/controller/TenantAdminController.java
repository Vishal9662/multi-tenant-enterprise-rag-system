package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.CreateTenantRequest;
import com.vhgintelligence.rag.dto.TenantAuditResponse;
import com.vhgintelligence.rag.dto.TenantOffboardRequest;
import com.vhgintelligence.rag.dto.TenantResponse;
import com.vhgintelligence.rag.dto.TenantStatusChangeRequest;
import com.vhgintelligence.rag.service.TenantAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform-admin tenant lifecycle API. Authorization is enforced before this controller runs:
 * the token must carry the configured admin role. These paths deliberately do not require a
 * {@code tenant_id} claim.
 */
@RestController
@RequestMapping("/api/v1/admin/tenants")
@Validated
public class TenantAdminController {

    private static final Logger log = LoggerFactory.getLogger(TenantAdminController.class);
    private static final Pattern SAFE_CORRELATION_ID = Pattern.compile("^[A-Za-z0-9._-]{1,128}$");

    private final TenantAdminService tenantAdminService;

    public TenantAdminController(TenantAdminService tenantAdminService) {
        this.tenantAdminService = tenantAdminService;
    }

    @PostMapping
    public ResponseEntity<TenantResponse> create(
            @Valid @RequestBody CreateTenantRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Correlation-Id", required = false) String correlationId) {

        String actor = jwt.getSubject();
        String correlation = correlationId(correlationId);
        log.info("Tenant create requested: slug={} actor={} correlationId={}",
                request.slug(), actor, correlation);
        TenantResponse tenant = tenantAdminService.create(request, actor, correlation);
        return ResponseEntity.created(URI.create("/api/v1/admin/tenants/" + tenant.id()))
                .body(tenant);
    }

    @GetMapping
    public List<TenantResponse> list(
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        log.info("Tenant list requested: limit={}", limit);
        return tenantAdminService.list(limit);
    }

    @GetMapping("/{tenantId}")
    public TenantResponse get(@PathVariable UUID tenantId) {
        log.info("Tenant details requested: tenantId={}", tenantId);
        return tenantAdminService.get(tenantId);
    }

    @GetMapping("/{tenantId}/audit")
    public List<TenantAuditResponse> audit(
            @PathVariable UUID tenantId,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        log.info("Tenant audit requested: tenantId={} limit={}", tenantId, limit);
        return tenantAdminService.audit(tenantId, limit);
    }

    @PostMapping("/{tenantId}/suspend")
    public TenantResponse suspend(
            @PathVariable UUID tenantId,
            @Valid @RequestBody TenantStatusChangeRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Correlation-Id", required = false) String correlationId) {

        String actor = jwt.getSubject();
        String correlation = correlationId(correlationId);
        log.info("Tenant suspend requested: tenantId={} expectedVersion={} actor={} correlationId={}",
                tenantId, request.expectedVersion(), actor, correlation);
        return tenantAdminService.suspend(tenantId, request, actor, correlation);
    }

    @PostMapping("/{tenantId}/restore")
    public TenantResponse restore(
            @PathVariable UUID tenantId,
            @Valid @RequestBody TenantStatusChangeRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Correlation-Id", required = false) String correlationId) {

        String actor = jwt.getSubject();
        String correlation = correlationId(correlationId);
        log.info("Tenant restore requested: tenantId={} expectedVersion={} actor={} correlationId={}",
                tenantId, request.expectedVersion(), actor, correlation);
        return tenantAdminService.restore(tenantId, request, actor, correlation);
    }

    /**
     * Starts terminal offboarding. {@code 202 Accepted} means the tenant is suspended and the purge
     * is queued; {@code 200 OK} is the idempotent result for a tenant that is already deleted.
     */
    @PostMapping("/{tenantId}/offboard")
    public ResponseEntity<TenantResponse> offboard(
            @PathVariable UUID tenantId,
            @Valid @RequestBody TenantOffboardRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Correlation-Id", required = false) String correlationId) {

        String actor = jwt.getSubject();
        String correlation = correlationId(correlationId);
        log.info("Tenant offboard requested: tenantId={} expectedVersion={} actor={} correlationId={}",
                tenantId, request.expectedVersion(), actor, correlation);
        TenantResponse tenant = tenantAdminService.offboard(tenantId, request, actor, correlation);
        return "DELETED".equals(tenant.status())
                ? ResponseEntity.ok(tenant)
                : ResponseEntity.accepted().body(tenant);
    }

    private static String correlationId(String supplied) {
        return supplied != null && SAFE_CORRELATION_ID.matcher(supplied).matches()
                ? supplied : UUID.randomUUID().toString();
    }
}
