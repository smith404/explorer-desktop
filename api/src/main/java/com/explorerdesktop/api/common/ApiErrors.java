// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import java.util.NoSuchElementException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns expected exceptions into clear responses. Anything else becomes a plain 500. */
@RestControllerAdvice
public class ApiErrors extends ResponseEntityExceptionHandler {

    private static final String OWN_CODE = "com.explorerdesktop.";

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ofOurs(e, HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return ofOurs(e, HttpStatus.NOT_FOUND);
    }

    /** Our own code words these for people. From a library they mean a fault in the program, which people cannot put right. */
    private ProblemDetail ofOurs(RuntimeException e, HttpStatus status) {
        StackTraceElement[] trace = e.getStackTrace();
        if (trace.length > 0 && trace[0].getClassName().startsWith(OWN_CODE)) {
            return ProblemDetail.forStatusAndDetail(status, e.getMessage());
        }
        logger.error("A request failed", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on the server");
    }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail conflict(ConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(BusyException.class)
    ProblemDetail busy(BusyException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail duplicate(DuplicateKeyException e) {
        logger.debug("Duplicate key", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "That already exists, or someone changed it at the same time");
    }
}
