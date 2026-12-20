package com.vhgintelligence.auth.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/invitations")
public class InvitationController {

    private static final Logger log = LoggerFactory.getLogger(InvitationController.class);
    private final IdentityAdminService service;

    public InvitationController(IdentityAdminService service) {
        this.service = service;
    }

    @PostMapping("/accept")
    public IdentityAdminService.AcceptedInvitation accept(
            @RequestBody IdentityAdminService.AcceptInvitationRequest request) {
        log.info("Tenant invitation acceptance requested");
        return service.acceptInvitation(request);
    }
}
