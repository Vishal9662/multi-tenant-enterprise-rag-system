package com.vhgintelligence.auth.identity;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-admin identity administration surface. Authorization is enforced server-side from
 * auth-service membership data: an ACTIVE membership in the path tenant with TENANT_ADMIN (D33).
 */
@RestController
@RequestMapping("/api/v1/auth/tenants/{tenantId}")
public class TenantIdentityController {

    private static final Logger log = LoggerFactory.getLogger(TenantIdentityController.class);
    private final IdentityAdminService service;

    public TenantIdentityController(IdentityAdminService service) {
        this.service = service;
    }

    @GetMapping("/roles")
    public List<IdentityAdminService.RoleResponse> listRoles(@PathVariable UUID tenantId, Authentication auth) {
        log.info("Tenant admin list roles requested: tenantId={} by={}", tenantId, actor(auth));
        return service.listRoles(tenantId);
    }

    @PostMapping("/roles")
    public IdentityAdminService.RoleResponse createRole(@PathVariable UUID tenantId,
                                                        @RequestBody IdentityAdminService.CreateRoleRequest request,
                                                        Authentication auth) {
        log.info("Tenant admin create role requested: tenantId={} by={}", tenantId, actor(auth));
        return service.createRole(tenantId, request, actor(auth));
    }

    @GetMapping("/members")
    public List<IdentityAdminService.MembershipResponse> listMembers(@PathVariable UUID tenantId,
                                                                     Authentication auth) {
        log.info("Tenant admin list members requested: tenantId={} by={}", tenantId, actor(auth));
        return service.listMembers(tenantId);
    }

    @PostMapping("/members/invite")
    public IdentityAdminService.InvitationResponse invite(@PathVariable UUID tenantId,
                                                          @RequestBody IdentityAdminService.InviteRequest request,
                                                          Authentication auth) {
        log.info("Tenant admin invite requested: tenantId={} by={}", tenantId, actor(auth));
        return service.invite(tenantId, request, actor(auth));
    }

    @PostMapping("/members/activate")
    public IdentityAdminService.MembershipResponse activate(@PathVariable UUID tenantId,
                                                            @RequestBody IdentityAdminService.ActivateRequest request,
                                                            Authentication auth) {
        log.info("Tenant admin activate requested: tenantId={} by={}", tenantId, actor(auth));
        return service.activate(tenantId, request, actor(auth));
    }

    @PutMapping("/members/{userId}/roles")
    public IdentityAdminService.MembershipResponse assignRoles(@PathVariable UUID tenantId,
                                                               @PathVariable UUID userId,
                                                               @RequestBody IdentityAdminService.AssignRolesRequest request,
                                                               Authentication auth) {
        log.info("Tenant admin assign roles requested: tenantId={} userId={} by={}",
                tenantId, userId, actor(auth));
        return service.assignRoles(tenantId, userId, request, actor(auth));
    }

    @PostMapping("/members/{userId}/disable")
    public IdentityAdminService.MembershipResponse disable(@PathVariable UUID tenantId,
                                                           @PathVariable UUID userId,
                                                           Authentication auth) {
        log.info("Tenant admin disable member requested: tenantId={} userId={} by={}",
                tenantId, userId, actor(auth));
        return service.disable(tenantId, userId, actor(auth));
    }

    @DeleteMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID tenantId, @PathVariable UUID userId, Authentication auth) {
        log.info("Tenant admin remove member requested: tenantId={} userId={} by={}",
                tenantId, userId, actor(auth));
        service.remove(tenantId, userId, actor(auth));
    }

    private static String actor(Authentication auth) {
        return auth == null ? null : auth.getName();
    }
}
