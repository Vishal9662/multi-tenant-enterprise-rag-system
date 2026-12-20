package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.config.AdminSecurityProperties;
import com.vhgintelligence.rag.dto.ProfileResponse;
import java.util.Collection;
import java.util.List;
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
        List<String> roles = authentication.getToken().getClaimAsStringList("tenant_roles");
        if (roles == null) {
            roles = authorities.stream()
                    .filter(a -> a.startsWith("ROLE_"))
                    .map(a -> a.substring("ROLE_".length()))
                    .sorted()
                    .toList();
        } else {
            roles = roles.stream().filter(r -> r != null && !r.isBlank()).map(String::trim).sorted().toList();
        }
        log.debug("Profile requested: subjectPresent={} tenantPresent={} admin={}",
                authentication.getToken().getSubject() != null, tenantId != null, admin);
        return new ProfileResponse(authentication.getToken().getSubject(), tenantId, admin, roles);
    }
}
