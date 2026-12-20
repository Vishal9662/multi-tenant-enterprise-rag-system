package com.vhgintelligence.auth.identity;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/admin")
public class IdentityAdminController {

    private static final Logger log = LoggerFactory.getLogger(IdentityAdminController.class);
    private final IdentityAdminService service;

    public IdentityAdminController(IdentityAdminService service) {
        this.service = service;
    }

    @PostMapping("/tenants/{tenantId}/members/invite")
    public IdentityAdminService.InvitationResponse invite(@PathVariable UUID tenantId,
                                                          @RequestBody IdentityAdminService.InviteRequest request,
                                                          Authentication auth) {
        log.info("Auth admin invite requested: tenantId={} by={}", tenantId, auth == null ? null : auth.getName());
        return service.invite(tenantId, request, auth == null ? null : auth.getName());
    }

    @PostMapping("/tenants/{tenantId}/members/activate")
    public IdentityAdminService.MembershipResponse activate(@PathVariable UUID tenantId,
                                                            @RequestBody IdentityAdminService.ActivateRequest request,
                                                            Authentication auth) {
        log.info("Auth admin activate requested: tenantId={} by={}", tenantId, auth == null ? null : auth.getName());
        return service.activate(tenantId, request);
    }

}
