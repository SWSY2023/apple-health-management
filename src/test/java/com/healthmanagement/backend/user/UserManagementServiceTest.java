package com.healthmanagement.backend.user;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healthmanagement.backend.security.HealthSecurityProperties;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class UserManagementServiceTest {
    private static final String PASSWORD = "initial-password-123";
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private TestUserRepository repository;
    private UserManagementService service;
    private HealthUserPrincipal admin;

    @BeforeEach
    void setUp() {
        repository = new TestUserRepository();
        service = new UserManagementService(repository, encoder);
        service.bootstrap(properties(PASSWORD));
        admin = (HealthUserPrincipal) service.loadUserByUsername("ADMIN");
    }

    @Test
    void bootstrapPersistsBcryptOnceAndDoesNotResetPasswordOnRestart() {
        var before = repository.findById(admin.id()).orElseThrow();
        assertTrue(encoder.matches(PASSWORD, before.passwordHash()));
        assertNotEquals(PASSWORD, before.passwordHash());

        service.bootstrap(properties("different-environment-secret"));

        assertEquals(1, repository.countUsers());
        assertEquals(before.passwordHash(), repository.findById(admin.id()).orElseThrow().passwordHash());
        assertTrue(admin.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("ROLE_VIEWER")));
        assertTrue(admin.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN")));
    }

    @Test
    void preventsDisablingOrDemotingLastEnabledAdmin() {
        var disable = assertThrows(UserManagementException.class, () -> service.updateAccess(admin, admin.id(),
                new UserDtos.UpdateAccessRequest(UserRole.ADMIN, false)));
        var demote = assertThrows(UserManagementException.class, () -> service.updateAccess(admin, admin.id(),
                new UserDtos.UpdateAccessRequest(UserRole.VIEWER, true)));

        assertEquals(HttpStatus.CONFLICT, disable.status());
        assertEquals(HttpStatus.CONFLICT, demote.status());
        assertTrue(service.isCurrentSession(admin));
        assertEquals(1, repository.countEnabledAdmins());
    }

    @Test
    void normalizedDuplicateUsernameIsRejectedAndViewerCannotManageUsers() {
        var created = service.create(admin, new UserDtos.CreateUserRequest("Reader", "reader-password-123", UserRole.VIEWER));
        var viewer = (HealthUserPrincipal) service.loadUserByUsername("reader");
        assertEquals("reader", created.username());
        assertEquals(HttpStatus.CONFLICT, assertThrows(UserManagementException.class,
                () -> service.create(admin, new UserDtos.CreateUserRequest("READER", "other-password-123", UserRole.VIEWER))).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(UserManagementException.class, () -> service.list(viewer)).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(UserManagementException.class,
                () -> service.updateAccess(viewer, admin.id(), new UserDtos.UpdateAccessRequest(UserRole.VIEWER, false))).status());
    }

    @Test
    void disabledOrChangedAccountsRevokeExistingSessionsAndStaleAdminCannotMutate() {
        var secondAdmin = service.create(admin,
                new UserDtos.CreateUserRequest("second-admin", "second-password-123", UserRole.ADMIN));
        var oldSession = (HealthUserPrincipal) service.loadUserByUsername(secondAdmin.username());
        service.updateAccess(admin, secondAdmin.id(), new UserDtos.UpdateAccessRequest(UserRole.ADMIN, false));

        assertFalse(service.isCurrentSession(oldSession));
        assertFalse(service.loadUserByUsername(secondAdmin.username()).isEnabled());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(UserManagementException.class,
                () -> service.create(oldSession, new UserDtos.CreateUserRequest("bad-user", "some-password-123", UserRole.ADMIN))).status());
        service.updateAccess(admin, secondAdmin.id(), new UserDtos.UpdateAccessRequest(UserRole.ADMIN, true));
        assertFalse(service.isCurrentSession(oldSession));
    }

    @Test
    void passwordChangeRequiresCurrentPasswordAndRevokesEveryOldSession() {
        var oldHash = repository.findById(admin.id()).orElseThrow().passwordHash();
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(UserManagementException.class,
                () -> service.changePassword(admin, new UserDtos.ChangePasswordRequest("incorrect", "new-password-1234"))).status());
        assertEquals(oldHash, repository.findById(admin.id()).orElseThrow().passwordHash());

        service.changePassword(admin, new UserDtos.ChangePasswordRequest(PASSWORD, "new-password-1234"));

        assertFalse(service.isCurrentSession(admin));
        var updated = repository.findById(admin.id()).orElseThrow();
        assertTrue(encoder.matches("new-password-1234", updated.passwordHash()));
        assertFalse(encoder.matches(PASSWORD, updated.passwordHash()));
    }

    @Test
    void rejectsUtf8PasswordsExceedingBcryptByteLimitAndDoesNotLeakCredentials() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(UserManagementException.class,
                () -> service.create(admin, new UserDtos.CreateUserRequest("reader", "健".repeat(25), UserRole.VIEWER))).status());
        assertFalse(properties(PASSWORD).toString().contains(PASSWORD));
        assertFalse(repository.findById(admin.id()).orElseThrow().toString().contains("$2a$"));
        assertFalse(new UserDtos.ChangePasswordRequest(PASSWORD, "new-password-123").toString().contains(PASSWORD));
        assertFalse(admin.toString().contains("$2a$"));
        admin.eraseCredentials();
        assertEquals(null, admin.getPassword());
    }

    @Test
    void invalidSecretConfigurationUsesFixedMessagesWithoutRejectedCredentials() {
        assertDoesNotThrow(() -> properties("twelve-chars"));
        for (String invalid : List.of("too-short", "健".repeat(25))) {
            var error = assertThrows(IllegalArgumentException.class, () -> properties(invalid));
            assertFalse(error.getMessage().contains(invalid));
        }
    }

    private HealthSecurityProperties properties(String password) {
        return new HealthSecurityProperties("admin", password,
                List.of("http://localhost:5173"));
    }
}
