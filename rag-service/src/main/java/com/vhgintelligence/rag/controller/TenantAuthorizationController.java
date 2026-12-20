package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.CreateTenantRoleRequest;
import com.vhgintelligence.rag.dto.InviteTenantMemberRequest;
import com.vhgintelligence.rag.dto.TenantMemberResponse;
import com.vhgintelligence.rag.dto.TenantRoleResponse;
import com.vhgintelligence.rag.service.TenantAuthorizationService;
import com.vhgintelligence.rag.tenant.TenantContext;
import com.vhgintelligence.rag.tenant.TenantId;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenant")
public class TenantAuthorizationController {

    private static final Logger log = LoggerFactory.getLogger(TenantAuthorizationController.class);
    private final TenantAuthorizationService service;

    public TenantAuthorizationController(TenantAuthorizationService service) {
        this.service = service;
    }

    @GetMapping("/roles")
    public List<TenantRoleResponse> listRoles(@AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Tenant roles list requested: tenantId={}", tenantId);
        return service.listRoles(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"));
    }

    @PostMapping("/roles")
    public TenantRoleResponse createRole(@Valid @RequestBody CreateTenantRoleRequest request,
                                         @AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Tenant role create requested: tenantId={} role={}", tenantId, request.name());
        return service.createRole(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), request, actor(jwt));
    }

    @GetMapping("/members")
    public List<TenantMemberResponse> listMembers(@AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Tenant members list requested: tenantId={}", tenantId);
        return service.listMembers(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"));
    }

    @PostMapping("/members")
    public TenantMemberResponse inviteMember(@Valid @RequestBody InviteTenantMemberRequest request,
                                             @AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Tenant member invite requested: tenantId={} emailPresent={}", tenantId, request.email() != null);
        return service.inviteMember(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), request, actor(jwt));
    }

    private static String iss(Jwt jwt) {
        Object iss = jwt.getClaims().get("iss");
        return iss == null ? "" : iss.toString();
    }

    private static String actor(Jwt jwt) {
        return jwt.getSubject() == null ? "unknown" : jwt.getSubject();
    }
}

