package com.linkforge.exception;

import java.sql.SQLException;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(UrlLifecycleException.class)
    ResponseEntity<Object> lifecycleFailure(UrlLifecycleException error, HttpServletRequest request) {
        var headers = new HttpHeaders();
        headers.setCacheControl("no-store");
        int status = error.getReason() == UrlLifecycleException.Reason.INVALID_EXPIRATION ? 400 : 410;
        return problem(status, error.getReason().name(), error.getMessage(), headers, request);
    }

    @ExceptionHandler(AliasException.class)
    ResponseEntity<Object> aliasFailure(AliasException error, HttpServletRequest request) {
        int status = error.getReason() == AliasException.Reason.ALIAS_ALREADY_EXISTS ? 409 : 400;
        return problem(status, error.getReason().name(), error.getMessage(), HttpHeaders.EMPTY, request);
    }

    @ExceptionHandler(InvalidAnalyticsRange.class)
    ResponseEntity<Object> invalidRange(InvalidAnalyticsRange error, HttpServletRequest request) {
        return problem(400, "INVALID_DATE_RANGE", "Provide a supported UTC calendar date range.", HttpHeaders.EMPTY, request);
    }

    @ExceptionHandler(InvalidPaginationException.class)
    ResponseEntity<Object> paginationFailure(InvalidPaginationException error, HttpServletRequest request) {
        return problem(400, "INVALID_PAGINATION", error.getMessage(), HttpHeaders.EMPTY, request);
    }

    @ExceptionHandler(AuthenticationFailure.class)
    ResponseEntity<Object> authenticationFailure(AuthenticationFailure error, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl("no-store");
        return switch (error.getReason()) {
            case INVALID_LOGIN_REQUEST ->
                    problem(400, "INVALID_LOGIN_REQUEST", "Provide a valid email and password.", headers, request);
            case INVALID_CREDENTIALS ->
                    problem(401, "INVALID_CREDENTIALS", "The email or password is incorrect.", headers, request);
            case INVALID_TOKEN -> {
                headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
                yield problem(401, "INVALID_TOKEN", "The access token is invalid or expired.", headers, request);
            }
        };
    }

    @ExceptionHandler(RegistrationException.class)
    ResponseEntity<Object> registrationFailure(RegistrationException error, HttpServletRequest request) {
        RegistrationException.Reason reason = error.getReason();
        int status = reason == RegistrationException.Reason.EMAIL_ALREADY_EXISTS ? 409 : 400;
        return problem(status, reason.name(), error.getMessage(), HttpHeaders.EMPTY, request);
    }

    @ExceptionHandler({InvalidUrlException.class, UrlNotFoundException.class, ShortCodeGenerationException.class})
    ResponseEntity<Object> domainFailure(RuntimeException error, HttpServletRequest request) {
        if (error instanceof InvalidUrlException) {
            return problem(400, "INVALID_URL", error.getMessage(), HttpHeaders.EMPTY, request);
        }
        if (error instanceof UrlNotFoundException) {
            return problem(404, "URL_NOT_FOUND", error.getMessage(), HttpHeaders.EMPTY, request);
        }
        return problem(503, "SHORT_CODE_GENERATION_FAILED", error.getMessage(), HttpHeaders.EMPTY, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception error, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return frameworkFailure(error, status.value(), headers, ((ServletWebRequest) request).getRequest());
    }

    private ResponseEntity<Object> frameworkFailure(Exception error, int status, HttpHeaders headers,
            HttpServletRequest request) {
        if (error instanceof HttpMessageNotReadableException) {
            return problem(status, "MALFORMED_JSON", "Provide a readable JSON request body.", headers, request);
        }
        return switch (status) {
            case 404 -> problem(status, "RESOURCE_NOT_FOUND", "No resource matches this path.", headers, request);
            case 405 -> problem(status, "METHOD_NOT_ALLOWED", "This method is unavailable for this path.", headers, request);
            case 415 -> problem(status, "UNSUPPORTED_MEDIA_TYPE", "This request content type is unsupported.", headers, request);
            default -> {
                if (status >= 500) {
                    LOG.error("Framework request failure ({})", error.getClass().getSimpleName());
                }
                yield problem(status, status >= 500 ? "INTERNAL_ERROR" : "REQUEST_ERROR",
                        status >= 500 ? "Unable to complete the request." : "The request could not be processed.",
                        headers, request);
            }
        };
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpectedFailure(Exception error, HttpServletRequest request) {
        if (error instanceof ErrorResponse framework) {
            return frameworkFailure(error, framework.getStatusCode().value(), framework.getHeaders(), request);
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotGetJdbcConnectionException || (cause instanceof SQLException sql
                    && sql.getSQLState() != null && sql.getSQLState().startsWith("08"))) {
                LOG.error("Database connection unavailable ({})", cause.getClass().getSimpleName());
                return problem(503, "DATABASE_UNAVAILABLE", "Database connection unavailable. Please try again.",
                        HttpHeaders.EMPTY, request);
            }
        }
        LOG.error("Unexpected request failure ({})", error.getClass().getSimpleName());
        return problem(500, "INTERNAL_ERROR", "Unable to complete the request.", HttpHeaders.EMPTY, request);
    }

    private ResponseEntity<Object> problem(int status, String code, String detail, HttpHeaders headers,
            HttpServletRequest request) {
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ApiProblems.create(status, code, detail, request));
    }
}
