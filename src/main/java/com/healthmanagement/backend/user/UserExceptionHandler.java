package com.healthmanagement.backend.user;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = UserController.class)
@Order(-1)
public class UserExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail unreadableUserRequest(HttpMessageNotReadableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Invalid JSON or user field type. role must be ADMIN or VIEWER.");
    }

    @ExceptionHandler(UserManagementException.class)
    public ProblemDetail invalidAccountOperation(UserManagementException exception) {
        return ProblemDetail.forStatusAndDetail(exception.status(), exception.getMessage());
    }
}
