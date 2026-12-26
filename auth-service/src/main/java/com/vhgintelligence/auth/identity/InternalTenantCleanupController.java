package com.vhgintelligence.auth.identity;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal service-to-service cleanup endpoint used by rag-service terminal offboarding. */
@RestController
@RequestMapping("/api/v1/auth/internal/tenants/{tenantId}")
public class InternalTenantCleanupController {

    private static final Logger log = LoggerFactory.getLogger(InternalTenantCleanupController.class);
    private final TenantIdentityCleanupService service;

    public InternalTenantCleanupController(TenantIdentityCleanupService service) {
        this.service = service;
    }

    @PostMapping("/cleanup")
    public TenantIdentityCleanupService.CleanupResponse cleanup(@PathVariable UUID tenantId,
                                                                 Authentication auth) {
        String actor = auth == null ? null : auth.getName();
        log.info("Internal tenant identity cleanup requested: tenantId={} actor={}", tenantId, actor);
        return service.cleanup(tenantId, actor);
    }
}
