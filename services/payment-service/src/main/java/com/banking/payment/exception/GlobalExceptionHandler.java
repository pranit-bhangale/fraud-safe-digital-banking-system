package com.banking.payment.exception;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Centralized exception handling across payment and webhook endpoints returning RFC 7807 ProblemDetail responses.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private ProblemDetail buildProblem(HttpStatus status, String detail, String errorType, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        problem.setType(URI.create("https://banking.com/errors/" + errorType));
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("path", request != null ? request.getRequestURI() : "N/A");
        return problem;
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
        log.warn("Authentication error: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(buildProblem(HttpStatus.UNAUTHORIZED, ex.getMessage(), "unauthorized", request));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        log.warn("Access denied: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(buildProblem(HttpStatus.FORBIDDEN, ex.getMessage(), "forbidden", request));
    }

    @ExceptionHandler(PaymentNotFoundException.class)
    public ResponseEntity<ProblemDetail> handlePaymentNotFound(PaymentNotFoundException ex, HttpServletRequest request) {
        log.warn("Payment order not found: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(buildProblem(HttpStatus.NOT_FOUND, ex.getMessage(), "payment-not-found", request));
    }

    @ExceptionHandler(DuplicateIdempotencyException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateIdempotency(DuplicateIdempotencyException ex, HttpServletRequest request) {
        log.warn("Duplicate idempotency conflict: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(buildProblem(HttpStatus.CONFLICT, ex.getMessage(), "idempotency-conflict", request));
    }

    @ExceptionHandler(PaymentProcessingException.class)
    public ResponseEntity<ProblemDetail> handlePaymentProcessing(PaymentProcessingException ex, HttpServletRequest request) {
        log.warn("Payment processing error: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "payment-processing-failed", request));
    }

    @ExceptionHandler(InvalidPaymentOrderException.class)
    public ResponseEntity<ProblemDetail> handleInvalidPaymentOrder(InvalidPaymentOrderException ex, HttpServletRequest request) {
        log.warn("Invalid payment order: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(buildProblem(HttpStatus.BAD_REQUEST, ex.getMessage(), "invalid-payment-order", request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.put(error.getField(), error.getDefaultMessage());
        }
        ProblemDetail problem = buildProblem(HttpStatus.BAD_REQUEST, "Validation failed.", "validation-failed", request);
        problem.setProperty("errors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        log.warn("Illegal argument: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(buildProblem(HttpStatus.BAD_REQUEST, ex.getMessage(), "invalid-argument", request));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(buildProblem(HttpStatus.METHOD_NOT_ALLOWED, ex.getMessage(), "method-not-allowed", request));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(buildProblem(HttpStatus.NOT_FOUND, "The requested resource was not found.", "not-found", request));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ProblemDetail> handleRuntimeException(RuntimeException ex, HttpServletRequest request) {
        log.error("Unhandled runtime exception in payment service: {}", ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(buildProblem(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.", "internal-error", request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleException(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception in payment service: {}", ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(buildProblem(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.", "internal-error", request));
    }
}
