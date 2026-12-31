package com.healthmanagement.backend.user;

import java.time.LocalDateTime;

/** Internal persistence model. Never return it from an HTTP endpoint. */
public record UserAccount(long id, String username, String passwordHash, UserRole role,
        boolean enabled, long sessionVersion, LocalDateTime createdAt, LocalDateTime updatedAt) {
    @Override
    public String toString() {
        return "UserAccount[id=" + id + ", username=" + username + ", role=" + role
                + ", enabled=" + enabled + ", credentials=REDACTED]";
    }
}
