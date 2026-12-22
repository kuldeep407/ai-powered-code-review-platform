package com.example.codereview.exception;

import org.springframework.http.HttpStatus;

public class GitHubIntegrationException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public GitHubIntegrationException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public GitHubIntegrationException(HttpStatus status, String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
