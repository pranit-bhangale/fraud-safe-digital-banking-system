package com.banking.gateway.exception;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.time.Instant;

/**
 * Centralized exception handler for API Gateway producing standard RFC 7807 ProblemDetail responses.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private ProblemDetail buildProblem(HttpStatus status, String detail, String errorType, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        problem.setType(URI.create("https://banking.com/errors/" + errorType));
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("path", request.getRequestURI());
        return problem;
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimit(RateLimitExceededException ex, HttpServletRequest request) {
        log.warn("Rate limit violation: key={}, path={}", ex.getClientKey(), request.getRequestURI());
        ProblemDetail problem = buildProblem(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), "rate-limit-exceeded", request);
        problem.setProperty("clientKey", ex.getClientKey());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(problem);
    }

    @ExceptionHandler(GatewayRoutingException.class)
    public ResponseEntity<ProblemDetail> handleRouting(GatewayRoutingException ex, HttpServletRequest request) {
        log.error("Gateway routing error: routeId={}, path={}", ex.getRouteId(), request.getRequestURI());
        ProblemDetail problem = buildProblem(HttpStatus.BAD_GATEWAY, ex.getMessage(), "routing-error", request);
        problem.setProperty("routeId", ex.getRouteId());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleGeneric(Exception ex, HttpServletRequest request) {
        log.error("Unhandled gateway exception on path {}: {}", request.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(buildProblem(HttpStatus.INTERNAL_SERVER_ERROR, "An internal gateway error occurred.", "internal-error", request));
    }
}
