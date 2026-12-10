package com.vhgintelligence.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Platform-admin authorization settings shared with the API contract. */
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
