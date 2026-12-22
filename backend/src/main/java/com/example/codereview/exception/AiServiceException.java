package com.example.codereview.exception;

import org.springframework.http.HttpStatus;

public class AiServiceException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final Integer retryAfterSeconds;

    public AiServiceException(HttpStatus status, String errorCode, String message) {
        this(status, errorCode, message, null, null);
    }

    public AiServiceException(HttpStatus status, String errorCode, String message, Integer retryAfterSeconds) {
        this(status, errorCode, message, retryAfterSeconds, null);
    }

    public AiServiceException(HttpStatus status, String errorCode, String message, Integer retryAfterSeconds, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
