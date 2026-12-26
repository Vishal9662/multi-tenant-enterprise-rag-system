package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.config.AdminSecurityProperties;
import com.vhgintelligence.rag.dto.ProfileResponse;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ProfileController {

    private static final Logger log = LoggerFactory.getLogger(ProfileController.class);
    private final AdminSecurityProperties adminProperties;

    public ProfileController(AdminSecurityProperties adminProperties) {
        this.adminProperties = adminProperties;
    }

    @GetMapping("/me")
    public ProfileResponse me(JwtAuthenticationToken authentication) {
        Collection<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        boolean admin = authorities.contains(adminProperties.requiredAuthority());
        String tenantId = authentication.getToken().getClaimAsString("tenant_id");
        // D33: tenant roles come only from the tenant_roles claim. Platform roles (ROLE_*) must
        // never leak into the tenant role list, and an absent claim means no tenant roles.
        List<String> claimedRoles = authentication.getToken().getClaimAsStringList("tenant_roles");
        List<String> roles = claimedRoles == null ? List.of() : claimedRoles.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(role -> !role.isEmpty())
                .map(role -> role.toUpperCase(Locale.ROOT))
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        log.debug("Profile requested: subjectPresent={} tenantPresent={} admin={} tenantRoleCount={}",
                authentication.getToken().getSubject() != null, tenantId != null, admin, roles.size());
        return new ProfileResponse(authentication.getToken().getSubject(), tenantId, admin, roles);
    }
}
