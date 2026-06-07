package com.crediteval.agent.controller;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns the failure modes of {@code POST /underwrite} into clean, typed HTTP
 * responses instead of raw 500s with leaked stack traces.
 *
 * <ul>
 *   <li>Bean-validation failures and unparseable bodies → 400 with field detail.</li>
 *   <li>Open circuit breaker (OpenAI down/over budget) → 503; the caller should
 *       retry later. The deterministic fallback already covers most LLM failures;
 *       a 503 only surfaces if the breaker itself rejects the call.</li>
 *   <li>Anything else → 500 with a generic message (no internal detail leaked).</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fields = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(fe -> fields.putIfAbsent(fe.getField(), fe.getDefaultMessage()));
        return body(HttpStatus.BAD_REQUEST, "validation failed", fields);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return body(HttpStatus.BAD_REQUEST, "request body is not readable JSON", null);
    }

    @ExceptionHandler(CallNotPermittedException.class)
    public ResponseEntity<Map<String, Object>> handleCircuitOpen(CallNotPermittedException ex) {
        log.warn("underwrite rejected: circuit breaker open ({})", ex.getMessage());
        return body(HttpStatus.SERVICE_UNAVAILABLE, "underwriting temporarily unavailable, retry later", null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception ex) {
        log.error("unhandled error in underwrite", ex);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "internal error", null);
    }

    private static ResponseEntity<Map<String, Object>> body(HttpStatus status, String message, Map<String, String> fields) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("timestamp", Instant.now().toString());
        b.put("status", status.value());
        b.put("error", message);
        if (fields != null && !fields.isEmpty()) {
            b.put("fields", fields);
        }
        return ResponseEntity.status(status).body(b);
    }
}
