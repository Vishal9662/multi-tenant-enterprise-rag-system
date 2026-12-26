package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.tenant.TenantId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Tenant authorization derived only from validated JWT claims (D33). The {@code tenant_roles}
 * claim is the complete effective tenant-role list for the selected tenant; there is no local
 * role catalog or membership lookup. An absent or blank claim means no roles (fail closed).
 */
@Service
public class TenantAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(TenantAuthorizationService.class);

    public List<String> effectiveRoles(TenantId tenantId, List<String> tokenTenantRoles) {
        if (tokenTenantRoles == null) {
            log.warn("Tenant roles claim absent; denying tenant access: tenantId={}", tenantId);
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String role : tokenTenantRoles) {
            if (role != null && !role.isBlank()) {
                normalized.add(role.trim().toUpperCase(Locale.ROOT));
            }
        }
        log.debug("Effective roles resolved from token claim: tenantId={} roleCount={}",
                tenantId, normalized.size());
        return List.copyOf(normalized);
    }

    /**
     * Validates that every requested audience role is held by the caller in the validated
     * {@code tenant_roles} claim. Returns the canonical uppercase role names. No local role catalog
     * exists, so a name not held in the claim is rejected with 403.
     */
    public List<String> resolveGrantableRoles(TenantId tenantId, List<String> tokenTenantRoles,
                                              List<String> requestedRoles) {
        List<String> roleNames = normalizeRoleNames(requestedRoles);
        List<String> effective = effectiveRoles(tenantId, tokenTenantRoles);
        for (String role : roleNames) {
            if (!effective.contains(role)) {
                log.warn("Rejected document audience role not held by caller: tenantId={} role={} "
                        + "effectiveRoleCount={}", tenantId, role, effective.size());
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Cannot grant role not held by caller: " + role);
            }
        }
        return roleNames;
    }

    private static List<String> normalizeRoleNames(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one role is required");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String role : roles) {
            normalized.add(normalizeRoleName(role));
        }
        return List.copyOf(normalized);
    }

    private static String normalizeRoleName(String role) {
        if (role == null || role.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role name is required");
        }
        return role.trim().toUpperCase(Locale.ROOT);
    }
}
