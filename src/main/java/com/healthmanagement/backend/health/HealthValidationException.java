package com.healthmanagement.backend.health;

public class HealthValidationException extends RuntimeException {
    public HealthValidationException(String message) {
        super(message);
    }
}
