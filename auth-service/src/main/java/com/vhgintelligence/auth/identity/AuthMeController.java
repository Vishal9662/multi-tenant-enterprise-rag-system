package com.vhgintelligence.auth.identity;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthMeController {

    private static final Logger log = LoggerFactory.getLogger(AuthMeController.class);
    private final IdentityRepository identities;
    private final TenantSelectionResolver selections;
    private final IdentityAuditService audit;

    public AuthMeController(IdentityRepository identities, TenantSelectionResolver selections,
                            IdentityAuditService audit) {
        this.identities = identities;
        this.selections = selections;
        this.audit = audit;
    }

    @GetMapping("/me")
    public AuthMeResponse me(Authentication authentication) {
        return responseFor(requireActiveUser(authentication));
    }

    /**
     * Server-side tenant selection for users with multiple ACTIVE memberships. The selection is
     * persisted on the user and picked up by the next access-token issuance (for example after the
     * BFF refreshes its token). Only ACTIVE memberships are accepted.
     */
    @PutMapping("/me/tenant")
    public AuthMeResponse selectTenant(@RequestBody SelectTenantRequest request,
                                       Authentication authentication) {
        UserIdentity user = requireActiveUser(authentication);
        UUID tenantId = request == null ? null : request.tenantId();
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        MembershipView membership = identities.findMembership(user.id(), tenantId)
                .filter(candidate -> "ACTIVE".equals(candidate.status()))
                .orElseThrow(() -> {
                    log.warn("Rejected tenant selection without an ACTIVE membership: userId={} tenantId={}",
                            user.id(), tenantId);
                    return new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "No active membership for tenant");
                });
        identities.updateSelectedTenant(user.id(), tenantId);
        audit.record("TENANT_SELECTED", tenantId, null, user.id(), user.id(), null);
        log.info("Tenant selected: userId={} tenantId={} roleCount={}",
                user.id(), tenantId, membership.roles().size());
        return responseFor(user);
    }

    private UserIdentity requireActiveUser(Authentication authentication) {
        String email = authentication == null ? null : authentication.getName();
        if (email == null || email.isBlank()) {
            throw new org.springframework.security.authentication.BadCredentialsException("Unauthenticated");
        }
        UserIdentity user = identities.findByEmail(email)
                .orElseThrow(() -> new org.springframework.security.authentication.BadCredentialsException("Unknown user"));
        if (!"ACTIVE".equals(user.status()) || !user.emailVerified()) {
            log.warn("Denied /me for inactive identity: userId={} status={} emailVerified={}",
                    user.id(), user.status(), user.emailVerified());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is not active");
        }
        return user;
    }

    private AuthMeResponse responseFor(UserIdentity user) {
        List<String> platformRoles = identities.findPlatformRoles(user.id());
        List<MembershipView> memberships = identities.findMemberships(user.id());
        TenantSelectionResolver.Resolved resolved = selections.resolve(user.id());
        UUID activeTenantId = resolved.selected().map(MembershipView::tenantId).orElse(null);
        List<String> activeTenantRoles = resolved.selected().map(MembershipView::roles).orElse(List.of());
        log.info("Auth /me resolved: userId={} memberships={} activeTenantId={} platformRoles={}",
                user.id(), memberships.size(), activeTenantId, platformRoles.size());
        return new AuthMeResponse(user.id().toString(), user.email(), user.displayName(),
                user.emailVerified(), platformRoles, memberships, activeTenantId, activeTenantRoles);
    }

    public record SelectTenantRequest(UUID tenantId) {
    }
}
