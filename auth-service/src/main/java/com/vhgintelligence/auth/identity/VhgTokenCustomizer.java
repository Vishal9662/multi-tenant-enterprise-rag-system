package com.vhgintelligence.auth.identity;

import com.vhgintelligence.auth.config.AuthProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.stereotype.Component;

/**
 * Adds VHG identity claims to access tokens. Roles come from auth-owned membership data.
 * tenant_id/tenant_roles are included when the principal has one ACTIVE tenant membership, or for
 * multiple ACTIVE memberships when the user has stored a valid server-side tenant selection.
 * Disabled or unverified identities are denied here, which also closes refresh-token renewal.
 */
@Component
public class VhgTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

    private static final Logger log = LoggerFactory.getLogger(VhgTokenCustomizer.class);
    private final IdentityRepository identities;
    private final TenantSelectionResolver selections;
    private final String apiAudience;

    public VhgTokenCustomizer(IdentityRepository identities, TenantSelectionResolver selections,
                              AuthProperties properties) {
        if (properties == null || properties.apiAudience() == null || properties.apiAudience().isBlank()) {
            throw new IllegalStateException("vhg.auth.api-audience must be configured");
        }
        this.identities = identities;
        this.selections = selections;
        this.apiAudience = properties.apiAudience();
        log.info("Configured access-token audience: {}", apiAudience);
    }

    @Override
    public void customize(JwtEncodingContext context) {
        if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
            return;
        }
        // Authorization Server defaults aud to the client id; resource services validate the API
        // audience instead. azp still records the client that obtained the token.
        // Use a mutable List: Spring serializes authorization metadata with a polymorphic
        // validator that rejects JDK immutable collection implementations (for example List12).
        context.getClaims().audience(new ArrayList<>(List.of(apiAudience)));
        Authentication principal = context.getPrincipal();
        String email = principal == null ? null : principal.getName();
        if (email == null || email.isBlank()) {
            return;
        }
        identities.findByEmail(email).ifPresent(user -> {
            if (!"ACTIVE".equals(user.status()) || !user.emailVerified()) {
                log.warn("Denied token issuance for inactive identity: userId={} status={} emailVerified={}",
                        user.id(), user.status(), user.emailVerified());
                throw new OAuth2AuthenticationException(
                        new OAuth2Error("invalid_grant", "Account is not active", null));
            }
            context.getClaims().claim("vhg_user_id", user.id().toString());
            context.getClaims().claim("email", user.email());

            List<String> platformRoles = identities.findPlatformRoles(user.id());
            if (!platformRoles.isEmpty()) {
                // Spring Authorization Server persists token claims with polymorphic metadata;
                // use stable collection types supported by its safe Jackson validator.
                context.getClaims().claim("roles", new ArrayList<>(platformRoles));
            }

            TenantSelectionResolver.Resolved resolved = selections.resolve(user.id());
            if (resolved.selected().isPresent()) {
                MembershipView m = resolved.selected().get();
                context.getClaims().claim("tenant_id", m.tenantId().toString());
                // Always emit tenant_roles for a selected tenant so resource services can trust the claim.
                context.getClaims().claim("tenant_roles", new ArrayList<>(m.roles()));
                log.info("Issued access token claims: userId={} tenantId={} platformRoles={} tenantRoles={}",
                        user.id(), m.tenantId(), platformRoles.size(), m.roles().size());
            } else {
                log.info("Issued access token claims without tenant selection: userId={} activeMemberships={} platformRoles={}",
                        user.id(), resolved.activeMemberships(), platformRoles.size());
            }
        });
    }

    public static List<String> roleNames(Authentication auth) {
        if (auth == null || auth.getAuthorities() == null) {
            return List.of();
        }
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a != null && !a.isBlank()).sorted().collect(Collectors.toList());
    }

    public static UUID parseUuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }
}
