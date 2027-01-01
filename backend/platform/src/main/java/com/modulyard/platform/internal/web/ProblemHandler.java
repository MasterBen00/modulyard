package com.modulyard.platform.internal.web;

import com.modulyard.platform.Problem;
import java.util.LinkedHashMap;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Gives every error the same shape: a message for the person, and messages for single fields. */
@RestControllerAdvice
class ProblemHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler
    ResponseEntity<ProblemDetail> known(Problem problem) {
        var detail = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(problem.status()), problem.getMessage());
        detail.setProperty("fields", problem.fields());
        return ResponseEntity.status(problem.status()).body(detail);
    }

    /** The address expects a file, but none came, or it stopped on the way. One that is too large is answered by the class this builds on. */
    @ExceptionHandler
    ResponseEntity<ProblemDetail> withoutFile(MultipartException e) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "No file arrived. Choose the file and try again."));
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            // The database refuses every change of a company on hold.
            if (cause instanceof java.sql.SQLException sql && "25006".equals(sql.getSQLState()) && com.modulyard.platform.Actor.find().map(com.modulyard.platform.Actor::held).orElse(false))
                return known(Problem.notAllowed("This company is on hold. You can look at everything and download it, but nothing can be changed."));
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) if (cause instanceof java.sql.SQLException sql) {
            // Two people changed the same things at the same moment, each waiting for the other.
            if ("40P01".equals(sql.getSQLState()) || "40001".equals(sql.getSQLState())) return known(Problem.conflict("Someone else was changing the same thing at this moment. Nothing was saved, so try again."));
            var said = switch (String.valueOf(sql.getSQLState())) {
                case "22021", "22P05" -> "This text has a character that cannot be saved. Type it again instead of copying it.";
                case "22003" -> "A number is too large.";
                case "22008" -> "A date is too far away.";
                case "23503" -> "Something in this no longer exists, or something else still needs it. Nothing was saved.";
                case "23514" -> "One of the values is not possible here. Nothing was saved.";
                default -> null;
            };
            if (said == null) continue;
            // The module should have checked this itself with a better message.
            LoggerFactory.getLogger(ProblemHandler.class).warn("The database refused a value: {}", sql.getMessage());
            return known(Problem.invalid(said));
        }
        var outage = Outage.said(e);
        if (outage != null) {
            Outage.log(outage, e);
            return known(Problem.unavailable(outage));
        }
        LoggerFactory.getLogger(ProblemHandler.class).error("Unexpected problem", e);
        return ResponseEntity.internalServerError().body(ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side. Nothing was saved."));
    }

    /** A date or another value that was refused while the request was read. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, org.springframework.http.HttpHeaders headers,
            org.springframework.http.HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) if (cause instanceof Problem problem) {
            var known = known(problem);
            return ResponseEntity.status(known.getStatusCode()).body(known.getBody());
        }
        return super.handleExceptionInternal(e, body, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
            org.springframework.http.HttpHeaders headers, org.springframework.http.HttpStatusCode status,
            org.springframework.web.context.request.WebRequest request) {
        var fields = new LinkedHashMap<String, String>();
        e.getBindingResult().getFieldErrors().forEach(f -> fields.putIfAbsent(f.getField(), f.getDefaultMessage()));
        var detail = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "Check the marked fields.");
        detail.setProperty("fields", fields);
        return ResponseEntity.unprocessableContent().body(detail);
    }
}
