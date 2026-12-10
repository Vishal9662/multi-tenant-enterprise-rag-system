package com.vhgintelligence.rag.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Renders RFC 9457 problem details for application exceptions carrying a ProblemDetail body. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ErrorResponseException.class)
    public ResponseEntity<ProblemDetail> handle(ErrorResponseException ex) {
        return ResponseEntity.status(ex.getStatusCode())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ex.getBody());
    }
}
