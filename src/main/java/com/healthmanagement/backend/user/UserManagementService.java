package com.healthmanagement.backend.user;

import com.healthmanagement.backend.security.HealthSecurityProperties;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagementService implements UserDetailsService {
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public UserManagementService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
    }

    /** The configured credentials are used once; restart never overwrites an existing account. */
    @Transactional
    public void bootstrap(HealthSecurityProperties properties) {
        users.lockAccounts();
        if (users.countUsers() == 0) {
            String username = normalizeUsername(properties.adminUsername());
            validatePassword(properties.adminPassword());
            users.create(username, encoder.encode(properties.adminPassword()), UserRole.ADMIN);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        String normalized = username == null ? "" : username.toLowerCase(Locale.ROOT);
        return users.findByUsername(normalized).map(HealthUserPrincipal::new)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials."));
    }

    @Transactional(readOnly = true)
    public Optional<UserAccount> findAccount(String username) {
        String normalized = username == null ? "" : username.toLowerCase(Locale.ROOT);
        return users.findByUsername(normalized);
    }

    @Transactional(readOnly = true)
    public boolean isCurrentSession(HealthUserPrincipal principal) {
        return users.findById(principal.id()).filter(account -> account.enabled()
                && account.sessionVersion() == principal.sessionVersion()
                && account.username().equals(principal.getUsername())
                && account.role() == principal.role()).isPresent();
    }

    @Transactional(readOnly = true)
    public List<UserDtos.UserResponse> list(HealthUserPrincipal actor) {
        requireAdmin(actor);
        return users.list().stream().map(UserDtos.UserResponse::from).toList();
    }

    @Transactional
    public UserDtos.UserResponse create(HealthUserPrincipal actor, UserDtos.CreateUserRequest request) {
        users.lockAccounts();
        requireAdmin(actor);
        String username = normalizeUsername(request.username());
        validatePassword(request.password());
        if (request.role() == null) {
            throw invalid("A role is required.");
        }
        if (users.findByUsername(username).isPresent()) {
            throw new UserManagementException(HttpStatus.CONFLICT, "The username is already in use.");
        }
        return UserDtos.UserResponse.from(users.create(username, encoder.encode(request.password()), request.role()));
    }

    @Transactional
    public UserDtos.UserResponse updateAccess(HealthUserPrincipal actor, long id, UserDtos.UpdateAccessRequest request) {
        users.lockAccounts();
        requireAdmin(actor);
        if (request.role() == null || request.enabled() == null) {
            throw invalid("A role and enabled state are required.");
        }
        var target = users.findById(id)
                .orElseThrow(() -> new UserManagementException(HttpStatus.NOT_FOUND, "The user does not exist."));
        if (target.role() == request.role() && target.enabled() == request.enabled()) {
            return UserDtos.UserResponse.from(target);
        }
        if (target.role() == UserRole.ADMIN && target.enabled()
                && (request.role() != UserRole.ADMIN || !request.enabled()) && users.countEnabledAdmins() <= 1) {
            throw new UserManagementException(HttpStatus.CONFLICT,
                    "At least one enabled administrator must remain.");
        }
        users.updateAccess(id, request.role(), request.enabled());
        return UserDtos.UserResponse.from(users.findById(id).orElseThrow());
    }

    @Transactional
    public void changePassword(HealthUserPrincipal actor, UserDtos.ChangePasswordRequest request) {
        users.lockAccounts();
        var account = requireActive(actor);
        validatePassword(request.newPassword());
        if (request.currentPassword() == null || request.currentPassword().getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(request.currentPassword(), account.passwordHash())) {
            throw new UserManagementException(HttpStatus.BAD_REQUEST, "The current password is incorrect.");
        }
        if (encoder.matches(request.newPassword(), account.passwordHash())) {
            throw invalid("The new password must differ from the current password.");
        }
        users.updatePassword(account.id(), encoder.encode(request.newPassword()));
    }

    private UserAccount requireActive(HealthUserPrincipal actor) {
        if (actor == null) {
            throw new UserManagementException(HttpStatus.UNAUTHORIZED, "Authentication is required.");
        }
        return users.findById(actor.id()).filter(account -> account.enabled()
                        && account.sessionVersion() == actor.sessionVersion()
                        && account.role() == actor.role())
                .orElseThrow(() -> new UserManagementException(HttpStatus.UNAUTHORIZED, "Please sign in again."));
    }

    private void requireAdmin(HealthUserPrincipal actor) {
        if (requireActive(actor).role() != UserRole.ADMIN) {
            throw new UserManagementException(HttpStatus.FORBIDDEN, "Administrator access is required.");
        }
    }

    private static String normalizeUsername(String username) {
        if (username == null || !username.matches("[A-Za-z0-9][A-Za-z0-9._-]{2,63}")) {
            throw invalid("Username must contain 3–64 ASCII letters, digits, dots, underscores or hyphens, "
                    + "and begin with a letter or digit.");
        }
        return username.toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (password == null || password.isBlank() || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw invalid("Password must contain at least 12 characters and at most 72 UTF-8 bytes.");
        }
    }

    private static UserManagementException invalid(String detail) {
        return new UserManagementException(HttpStatus.BAD_REQUEST, detail);
    }
}
