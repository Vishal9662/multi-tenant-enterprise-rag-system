package com.vhgintelligence.gateway.config;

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
import reactor.core.publisher.Flux;

/**
 * Maps the configured role claim to authorities at the edge. The service repeats this check; the
 * gateway check prevents unauthorized admin traffic from being proxied at all.
 */
public final class JwtRoleAuthoritiesConverter implements Converter<Jwt, Flux<GrantedAuthority>> {

    private final String roleClaim;

    public JwtRoleAuthoritiesConverter(String roleClaim) {
        this.roleClaim = roleClaim;
    }

    @Override
    public Flux<GrantedAuthority> convert(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();
        flatten(claimValue(jwt.getClaims(), roleClaim), roles);
        List<GrantedAuthority> authorities = new ArrayList<>(roles.size());
        for (String role : roles) {
            if (!role.isBlank()) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + role.trim()));
            }
        }
        return Flux.fromIterable(authorities);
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
