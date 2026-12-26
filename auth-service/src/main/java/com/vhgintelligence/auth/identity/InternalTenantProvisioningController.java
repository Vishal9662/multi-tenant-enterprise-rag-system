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

/**
 * Internal service-to-service onboarding endpoint used by rag-service tenant creation. Requires
 * the {@code internal.tenant-provisioning} client-credentials scope; browser tokens never carry it.
 */
@RestController
@RequestMapping("/api/v1/auth/internal/tenants/{tenantId}")
public class InternalTenantProvisioningController {

    private static final Logger log = LoggerFactory.getLogger(InternalTenantProvisioningController.class);
    private final IdentityAdminService service;

    public InternalTenantProvisioningController(IdentityAdminService service) {
        this.service = service;
    }

    @PostMapping("/provision")
    public IdentityAdminService.ProvisionResponse provision(
            @PathVariable UUID tenantId,
            @RequestBody IdentityAdminService.ProvisionRequest request,
            Authentication auth) {
        String actor = auth == null ? null : auth.getName();
        log.info("Internal tenant identity provisioning requested: tenantId={} actor={}", tenantId, actor);
        return service.provision(tenantId, request, actor);
    }
}
