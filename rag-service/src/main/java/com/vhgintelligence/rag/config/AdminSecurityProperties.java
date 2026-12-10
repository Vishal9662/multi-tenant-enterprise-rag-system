package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Platform-admin authorization settings.
 *
 * @param roleClaim JWT claim carrying role values. A dotted path (for example
 *                  {@code realm_access.roles}) is supported for Keycloak-style tokens.
 * @param role      role value that grants tenant lifecycle administration
 */
@ConfigurationProperties(prefix = "vhg.security.admin")
public record AdminSecurityProperties(String roleClaim, String role) {

    public AdminSecurityProperties {
        if (roleClaim == null || roleClaim.isBlank()) {
            roleClaim = "roles";
        }
        if (role == null || role.isBlank()) {
            role = "vhg-platform-admin";
        }
    }

    public String requiredAuthority() {
        return "ROLE_" + role;
    }
}
