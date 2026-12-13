package com.vhgintelligence.rag.tenant;

import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Establishes the tenant for the current request from the validated JWT (ADR-0002, ADR-0003).
 *
 * <p>Runs inside the Spring Security filter chain, after authentication. The tenant is read
 * exclusively from the {@code tenant_id} claim: a client-supplied {@code X-Tenant-Id} header is
 * ignored, which is what makes a direct call to this service unable to forge a tenant.
 *
 * <p>Client errors are written here rather than thrown, because exceptions raised in a filter
 * never reach {@code @RestControllerAdvice}.
 */
public class TenantContextFilter extends OncePerRequestFilter {

    /** Claim name agreed with the token issuer. */
    public static final String TENANT_CLAIM = "tenant_id";

    private static final Logger log = LoggerFactory.getLogger(TenantContextFilter.class);

    private static final String PROBLEM_BASE = "https://vhg-intelligence.dev/problems/";
    private static final String ADMIN_PATH_PREFIX = "/api/v1/admin/";
    private static final String PROFILE_PATH = "/api/v1/me";

    private final ObjectMapper objectMapper;
    private final TenantRegistry tenantRegistry;

    public TenantContextFilter(ObjectMapper objectMapper, TenantRegistry tenantRegistry) {
        this.objectMapper = objectMapper;
        this.tenantRegistry = tenantRegistry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        // Admin control-plane requests are authorized by a platform role, not by a tenant claim.
        // /me is an authenticated identity/profile probe and may be called by admins without tenant.
        if (isAdminRequest(request) || isProfileRequest(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        Jwt jwt = currentJwt();
        if (jwt == null) {
            // No authenticated principal: Spring Security's entry point produces the 401.
            filterChain.doFilter(request, response);
            return;
        }

        TenantId tenantId;
        try {
            tenantId = TenantId.parse(jwt.getClaimAsString(TENANT_CLAIM));
        } catch (MissingTenantClaimException ex) {
            log.warn("Rejected {} {}: token for subject={} has no tenant_id claim",
                    request.getMethod(), request.getRequestURI(), jwt.getSubject());
            writeProblem(response, HttpStatus.FORBIDDEN, "missing-tenant-claim", ex.getMessage());
            return;
        } catch (InvalidTenantIdException ex) {
            log.warn("Rejected {} {}: tenant_id claim is not a UUID (subject={})",
                    request.getMethod(), request.getRequestURI(), jwt.getSubject());
            writeProblem(response, HttpStatus.BAD_REQUEST, "invalid-tenant-id", ex.getMessage());
            return;
        }

        try {
            tenantRegistry.requireActive(tenantId);
        } catch (UnknownTenantException ex) {
            writeProblem(response, HttpStatus.FORBIDDEN, "unknown-tenant",
                    "Tenant is not registered");
            return;
        } catch (InactiveTenantException ex) {
            writeProblem(response, HttpStatus.FORBIDDEN, "tenant-not-active",
                    "Tenant is " + ex.status().name().toLowerCase(java.util.Locale.ROOT));
            return;
        } catch (TenantRegistryUnavailableException ex) {
            response.setHeader("Retry-After", "5");
            writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "tenant-registry-unavailable",
                    "Tenant registry is unavailable; retry later");
            return;
        }

        TenantContext.set(tenantId);
        MDC.put(TenantContext.MDC_KEY, tenantId.toString());
        log.debug("Tenant context established for {} {}", request.getMethod(), request.getRequestURI());
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(TenantContext.MDC_KEY);
            TenantContext.clear();
        }
    }

    private static Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return null;
        }
        // A Jwt principal only exists after successful token validation; anonymous principals are
        // strings, so they fall through to Spring Security's 401.
        return authentication.getPrincipal() instanceof Jwt jwt ? jwt : null;
    }

    private static boolean isAdminRequest(HttpServletRequest request) {
        return requestPath(request).startsWith(ADMIN_PATH_PREFIX);
    }

    private static boolean isProfileRequest(HttpServletRequest request) {
        return PROFILE_PATH.equals(requestPath(request));
    }

    private static String requestPath(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        return contextPath == null || contextPath.isEmpty()
                ? request.getRequestURI()
                : request.getRequestURI().substring(contextPath.length());
    }

    private void writeProblem(HttpServletResponse response, HttpStatus status, String type,
                              String detail) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(java.net.URI.create(PROBLEM_BASE + type));
        problem.setTitle(status.getReasonPhrase());

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
