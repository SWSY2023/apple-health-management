package com.healthmanagement.backend.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "health.security")
public record HealthSecurityProperties(
        @NotBlank String adminUsername,
        String adminPassword,
        @NotEmpty List<@NotBlank String> allowedOrigins) {
    public HealthSecurityProperties {
        // Bean Validation exposes rejected values in Boot's startup failure report. Validate secrets
        // here with fixed messages so an invalid credential is never included in that report.
        if (adminPassword == null || adminPassword.isBlank() || adminPassword.length() < 12
                || adminPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("HEALTH_ADMIN_PASSWORD must contain at least 12 characters "
                    + "and at most 72 UTF-8 bytes");
        }
        if (allowedOrigins != null && allowedOrigins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("CORS_ALLOWED_ORIGINS must list explicit origins, without wildcards");
        }
    }

    // Never include credentials in a generated record toString().
    @Override
    public String toString() {
        return "HealthSecurityProperties[credentials=REDACTED]";
    }
}
