package com.vhgintelligence.gateway.bff;

import com.vhgintelligence.gateway.config.AdminSecurityProperties;
import com.vhgintelligence.gateway.config.JwtRoleAuthoritiesConverter;
import java.io.Serializable;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.ReactiveOAuth2UserService;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

/**
 * Copies platform role authorities from the BFF access token onto the OIDC session principal so the
 * gateway's admin edge guard applies to browser sessions as well as Bearer clients. The downstream
 * service still re-validates the relayed JWT on every request, so this is a coarse edge gate.
 */
public class AdminAwareOidcUserService implements ReactiveOAuth2UserService<OidcUserRequest, OidcUser> {

    private static final Logger log = LoggerFactory.getLogger(AdminAwareOidcUserService.class);

    private final ReactiveOAuth2UserService<OidcUserRequest, OidcUser> delegate;
    private final ReactiveJwtDecoder jwtDecoder;
    private final JwtRoleAuthoritiesConverter authoritiesConverter;

    public AdminAwareOidcUserService(ReactiveOAuth2UserService<OidcUserRequest, OidcUser> delegate,
                                     ReactiveJwtDecoder jwtDecoder,
                                     AdminSecurityProperties adminProperties) {
        this.delegate = delegate;
        this.jwtDecoder = jwtDecoder;
        this.authoritiesConverter = new JwtRoleAuthoritiesConverter(adminProperties.roleClaim());
    }

    @Override
    public Mono<OidcUser> loadUser(OidcUserRequest userRequest) {
        return delegate.loadUser(userRequest)
                .flatMap(user -> withRoleAuthorities(user, userRequest.getAccessToken().getTokenValue()));
    }

    private Mono<OidcUser> withRoleAuthorities(OidcUser user, String accessToken) {
        return jwtDecoder.decode(accessToken)
                .flatMapMany(authoritiesConverter::convert)
                .collectList()
                .map(roleAuthorities -> merge(user, roleAuthorities))
                .onErrorResume(error -> {
                    // Login still succeeds, but the session carries no admin authority; the
                    // downstream service remains the authoritative role check.
                    log.warn("Could not read role claims from BFF access token; admin edge guard will "
                            + "deny this session until a new login: {}", error.getMessage());
                    return Mono.just(user);
                });
    }

    private static OidcUser merge(OidcUser user, List<GrantedAuthority> roleAuthorities) {
        if (roleAuthorities.isEmpty()) {
            return user;
        }
        LinkedHashSet<GrantedAuthority> merged = new LinkedHashSet<>(user.getAuthorities());
        merged.addAll(roleAuthorities);
        if (merged.size() == user.getAuthorities().size()) {
            return user;
        }
        return new RoleAwareOidcUser(user, List.copyOf(merged));
    }

    /**
     * Serializable because the BFF stores the authentication in a Redis-backed WebFlux session
     * using JDK serialization; a non-serializable wrapper fails the login callback.
     */
    private static final class RoleAwareOidcUser implements OidcUser, Serializable {

        private static final long serialVersionUID = 1L;

        private final OidcUser delegate;
        private final Collection<? extends GrantedAuthority> authorities;

        private RoleAwareOidcUser(OidcUser delegate, Collection<? extends GrantedAuthority> authorities) {
            this.delegate = delegate;
            this.authorities = authorities;
        }

        @Override
        public Map<String, Object> getClaims() {
            return delegate.getClaims();
        }

        @Override
        public OidcUserInfo getUserInfo() {
            return delegate.getUserInfo();
        }

        @Override
        public OidcIdToken getIdToken() {
            return delegate.getIdToken();
        }

        @Override
        public Collection<? extends GrantedAuthority> getAuthorities() {
            return authorities;
        }

        @Override
        public Map<String, Object> getAttributes() {
            return delegate.getAttributes();
        }

        @Override
        public String getName() {
            return delegate.getName();
        }
    }
}
