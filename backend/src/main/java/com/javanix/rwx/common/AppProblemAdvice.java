package com.javanix.rwx.common;

import com.javanix.portal.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * The problems that only RWX has; the generic ones (validation, not found, limits, the request size, a query timeout,
 * the security problems) come from the shared libraries. Details are static: nothing user-controlled is echoed.
 */
@RestControllerAdvice
class AppProblemAdvice {

    @ExceptionHandler(GoneException.class)
    ProblemDetail gone(GoneException ex) {
        return Problems.of(HttpStatus.GONE, "gone", "The item was deleted.");
    }

    @ExceptionHandler(DuplicateException.class)
    ProblemDetail duplicate(DuplicateException ex) {
        var p = Problems.of(HttpStatus.CONFLICT, "duplicate", "Already in the library.");
        p.setProperty("existingId", ex.existingId());
        return p;
    }
}
