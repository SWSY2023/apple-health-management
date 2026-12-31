package com.healthmanagement.backend.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

public final class UserDtos {
    private UserDtos() {}

    public record CreateUserRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{2,63}") String username,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotNull UserRole role) {
        @Override
        public String toString() {
            return "CreateUserRequest[username=" + username + ", role=" + role + ", password=REDACTED]";
        }
    }

    public record UpdateAccessRequest(@NotNull UserRole role, @NotNull Boolean enabled) {}

    public record ChangePasswordRequest(@NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(min = 12, max = 72) String newPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[passwords=REDACTED]";
        }
    }

    public record UserResponse(long id, String username, UserRole role, boolean enabled,
            LocalDateTime createdAt, LocalDateTime updatedAt) {
        static UserResponse from(UserAccount account) {
            return new UserResponse(account.id(), account.username(), account.role(), account.enabled(),
                    account.createdAt(), account.updatedAt());
        }
    }
}
