package com.example.bankdemo.web;

import com.example.bankdemo.service.ApiException;
import com.example.bankdemo.service.LedgerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private ResponseEntity<Map<String, Object>> body(HttpStatus st, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", st.value()); m.put("error", st.getReasonPhrase()); m.put("message", msg);
        return ResponseEntity.status(st).body(m);
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> api(ApiException e) { return body(e.status, e.getMessage()); }

    /**
     * Thrown by a guarded UPDATE when the database refused a debit (insufficient funds / guard
     * failed). The surrounding transaction has already been rolled back, so the balance is exactly
     * where it was; this only turns the situation into a clean HTTP 400.
     */
    @ExceptionHandler(LedgerService.InsufficientFunds.class)
    public ResponseEntity<Map<String, Object>> insufficient(LedgerService.InsufficientFunds e) {
        return body(HttpStatus.BAD_REQUEST, "Insufficient funds");
    }

    /**
     * A database problem (MySQL down mid-request, constraint violation, deadlock, ...). The
     * transaction is rolled back by Spring before this handler runs; we say so instead of
     * returning a generic 500 that could be mistaken for "it worked".
     */
    @ExceptionHandler({org.springframework.dao.DataAccessException.class,
                       org.springframework.transaction.CannotCreateTransactionException.class,
                       java.sql.SQLException.class})
    public ResponseEntity<Map<String, Object>> database(Exception e) {
        log.error("Database error - transaction rolled back", e);
        return body(HttpStatus.SERVICE_UNAVAILABLE,
                "The database operation failed and was rolled back. No money moved. Check that the MySQL server is running and try again.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream().findFirst()
                .map(f -> f.getField() + ": " + f.getDefaultMessage()).orElse("Invalid request");
        return body(HttpStatus.BAD_REQUEST, msg);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> unreadable(Exception e) {
        return body(HttpStatus.BAD_REQUEST, "Malformed request: check field names, number and date formats");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> other(Exception e) {
        log.error("Unhandled error", e);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error. The operation was rolled back.");
    }
}
