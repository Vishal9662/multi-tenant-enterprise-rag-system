package com.vhgintelligence.rag.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Maps a configured JWT role claim to Spring Security authorities.
 *
 * <p>Only the configured claim is trusted. Missing, blank, or malformed values produce no
 * authorities, so authorization denies by default. A dotted claim path supports IdPs that nest
 * roles (for example {@code realm_access.roles}).
 */
public final class JwtRoleAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private final String roleClaim;

    public JwtRoleAuthoritiesConverter(String roleClaim) {
        this.roleClaim = roleClaim;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Object value = claimValue(jwt.getClaims(), roleClaim);
        Set<String> roles = new LinkedHashSet<>();
        flatten(value, roles);
        List<GrantedAuthority> authorities = new ArrayList<>(roles.size());
        for (String role : roles) {
            if (!role.isBlank()) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + role.trim()));
            }
        }
        return authorities;
    }

    private static Object claimValue(Map<String, Object> claims, String path) {
        Object current = claims.get(path);
        if (current != null || !path.contains(".")) {
            return current;
        }
        current = claims;
        for (String segment : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
        }
        return current;
    }

    private static void flatten(Object value, Set<String> roles) {
        if (value instanceof String string) {
            roles.add(string);
        } else if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                flatten(item, roles);
            }
        } else if (value instanceof Object[] array) {
            for (Object item : array) {
                flatten(item, roles);
            }
        }
    }
}
