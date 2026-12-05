package com.vhgintelligence.rag.tenant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps tenant failures raised from application code (not the filter) to RFC 9457 responses.
 *
 * <p>Client-facing 401/400/403 responses are written by {@link TenantContextFilter} directly,
 * because filter exceptions never reach this advice.
 */
@RestControllerAdvice
public class TenantExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(TenantExceptionHandler.class);

    @ExceptionHandler(MissingTenantContextException.class)
    public ProblemDetail handleMissingTenantContext(MissingTenantContextException ex) {
        log.error("Tenant-scoped code ran without a tenant context: {}", ex.getMessage(), ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Request is not tenant-scoped; this is a server-side defect.");
        problem.setType(java.net.URI.create("https://vhg-intelligence.dev/problems/missing-tenant-context"));
        problem.setTitle(HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase());
        return problem;
    }
}
