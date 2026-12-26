package com.vhgintelligence.auth.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Maps VHG platform {@code roles} claims to {@code ROLE_<name>} authorities and OAuth2
 * {@code scope} values to {@code SCOPE_<name>} authorities. Internal client-credentials tokens
 * therefore authorize service endpoints by scope while user tokens carry only their granted roles.
 */
public class JwtRoleAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final Logger log = LoggerFactory.getLogger(JwtRoleAuthoritiesConverter.class);

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles != null) {
            for (String role : roles) {
                if (role != null && !role.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role.trim()));
                }
            }
        }
        Object scopeClaim = jwt.getClaims().get("scope");
        if (scopeClaim instanceof Collection<?> scopes) {
            for (Object scope : scopes) {
                if (scope != null && !scope.toString().isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope.toString().trim()));
                }
            }
        } else if (scopeClaim instanceof String scopes) {
            for (String scope : scopes.split("\\s+")) {
                if (!scope.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope.trim()));
                }
            }
        }
        log.debug("Mapped JWT authorities: roles={} authorities={}",
                roles == null ? 0 : roles.size(), authorities.size());
        return authorities;
    }
}
