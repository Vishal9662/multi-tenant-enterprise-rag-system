package com.vhgintelligence.auth.config;

import com.vhgintelligence.auth.identity.IdentityRepository;
import com.vhgintelligence.auth.identity.MembershipView;
import com.vhgintelligence.auth.identity.TenantRoleNames;
import com.vhgintelligence.auth.identity.UserIdentity;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Access rules for auth-service's own API. These endpoints are reached by the BFF with a relayed
 * Bearer token; a form-login session cookie alone must never authorize them.
 */
final class AuthApiAccess {

    static final String ADMIN_AUTHORITY = "ROLE_vhg-platform-admin";
    static final String INTERNAL_CLEANUP_SCOPE = "internal.tenant-cleanup";
    static final String INTERNAL_CLEANUP_AUTHORITY = "SCOPE_" + INTERNAL_CLEANUP_SCOPE;
    static final String INTERNAL_PROVISIONING_SCOPE = "internal.tenant-provisioning";
    static final String INTERNAL_PROVISIONING_AUTHORITY = "SCOPE_" + INTERNAL_PROVISIONING_SCOPE;
    static final String INVITATION_ACCEPT = "/api/v1/auth/invitations/accept";

    private static final Logger log = LoggerFactory.getLogger(AuthApiAccess.class);

    private AuthApiAccess() {
    }

    static AuthorizationManager<RequestAuthorizationContext> bearerOnly() {
        return (authentication, context) -> decide(authentication.get(), context, false);
    }

    static AuthorizationManager<RequestAuthorizationContext> platformAdmin() {
        return (authentication, context) -> decide(authentication.get(), context, true);
    }

    /**
     * Internal service endpoints accept only a client-credentials access token carrying the scope
     * required by that endpoint. Browser/BFF tokens never include internal scopes.
     */
    static AuthorizationManager<RequestAuthorizationContext> serviceClient(String requiredAuthority) {
        return (authentication, context) -> decideServiceClient(authentication.get(), context, requiredAuthority);
    }

    /**
     * Tenant-admin access is resolved from auth-service's authoritative membership data (not from
     * token claims that may be stale): Bearer JWT, active verified user, ACTIVE membership in the
     * path tenant, and the canonical TENANT_ADMIN role.
     */
    static AuthorizationManager<RequestAuthorizationContext> tenantAdmin(IdentityRepository identities) {
        return (authentication, context) -> decideTenantAdmin(authentication.get(), context, identities);
    }

    /**
     * CSRF stays enforced for cookie-authenticated writes (including form login). Only two cases are
     * exempt: Bearer writes under {@code /api/v1/auth/**}, where the gateway already enforced CSRF on
     * the browser session, and public invitation acceptance, which is authorised by the one-time
     * token in the body and protected by the gateway's CSRF cookie.
     */
    static RequestMatcher csrfExempt() {
        return request -> {
            String path = request.getRequestURI();
            if (INVITATION_ACCEPT.equals(path)) {
                return true;
            }
            if (!path.startsWith("/api/v1/auth/")) {
                return false;
            }
            String method = request.getMethod();
            if ("GET".equals(method) || "HEAD".equals(method)
                    || "OPTIONS".equals(method) || "TRACE".equals(method)) {
                return false;
            }
            String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
            return authorization != null
                    && authorization.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length());
        };
    }

    private static AuthorizationDecision decide(Authentication authentication,
                                                RequestAuthorizationContext context,
                                                boolean requireAdmin) {
        String path = context.getRequest() == null ? "unknown" : context.getRequest().getRequestURI();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            log.warn("Denied auth API request without a Bearer JWT: path={} authenticationType={}",
                    path, authenticationType(authentication));
            return new AuthorizationDecision(false);
        }
        if (requireAdmin && jwt.getAuthorities().stream()
                .noneMatch(authority -> ADMIN_AUTHORITY.equals(authority.getAuthority()))) {
            log.warn("Denied platform-admin auth API request: path={} subject={}", path, jwt.getName());
            return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(true);
    }

    private static AuthorizationDecision decideServiceClient(Authentication authentication,
                                                              RequestAuthorizationContext context,
                                                              String requiredAuthority) {
        String path = context.getRequest() == null ? "unknown" : context.getRequest().getRequestURI();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            log.warn("Denied internal auth API request without a Bearer JWT: path={} authenticationType={}",
                    path, authenticationType(authentication));
            return new AuthorizationDecision(false);
        }
        if (jwt.getAuthorities().stream()
                .noneMatch(authority -> requiredAuthority.equals(authority.getAuthority()))) {
            log.warn("Denied internal auth API request without required scope: path={} subject={} required={}",
                    path, jwt.getName(), requiredAuthority);
            return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(true);
    }

    private static AuthorizationDecision decideTenantAdmin(Authentication authentication,
                                                           RequestAuthorizationContext context,
                                                           IdentityRepository identities) {
        String path = context.getRequest() == null ? "unknown" : context.getRequest().getRequestURI();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            log.warn("Denied tenant admin auth API request without a Bearer JWT: path={} authenticationType={}",
                    path, authenticationType(authentication));
            return new AuthorizationDecision(false);
        }
        UUID tenantId = tenantIdFromPath(path);
        if (tenantId == null) {
            log.warn("Denied tenant admin auth API request with invalid tenant path: path={}", path);
            return new AuthorizationDecision(false);
        }
        String email = jwt.getName();
        if (email == null || email.isBlank()) {
            log.warn("Denied tenant admin auth API request without subject: path={} tenantId={}", path, tenantId);
            return new AuthorizationDecision(false);
        }
        UserIdentity user = identities.findByEmail(email).orElse(null);
        if (user == null || !"ACTIVE".equals(user.status()) || !user.emailVerified()) {
            log.warn("Denied tenant admin auth API request for inactive identity: path={} tenantId={} userId={}",
                    path, tenantId, user == null ? null : user.id());
            return new AuthorizationDecision(false);
        }
        MembershipView membership = identities.findMembership(user.id(), tenantId).orElse(null);
        if (membership == null || !"ACTIVE".equals(membership.status())
                || !membership.roles().contains(TenantRoleNames.TENANT_ADMIN)) {
            log.warn("Denied tenant admin auth API request: path={} tenantId={} userId={} membershipPresent={} status={}",
                    path, tenantId, user.id(), membership != null,
                    membership == null ? "NONE" : membership.status());
            return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(true);
    }

    private static UUID tenantIdFromPath(String path) {
        String prefix = "/api/v1/auth/tenants/";
        if (path == null || !path.startsWith(prefix)) {
            return null;
        }
        String rest = path.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        try {
            return UUID.fromString(rest.substring(0, slash));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String authenticationType(Authentication authentication) {
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return "anonymous";
        }
        return authentication.getClass().getSimpleName();
    }
}
