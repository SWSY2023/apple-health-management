package com.healthmanagement.backend.user;

import org.springframework.http.HttpStatus;

public class UserManagementException extends RuntimeException {
    private final HttpStatus status;

    public UserManagementException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
