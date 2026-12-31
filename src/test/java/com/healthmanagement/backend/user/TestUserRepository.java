package com.healthmanagement.backend.user;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Deterministic repository for service and HTTP filter tests; SQL behavior has separate integration coverage. */
public final class TestUserRepository implements UserRepository {
    private final Map<Long, UserAccount> accounts = new LinkedHashMap<>();
    private long nextId = 1;

    @Override
    public void lockAccounts() {}

    @Override
    public long countUsers() { return accounts.size(); }

    @Override
    public long countEnabledAdmins() {
        return accounts.values().stream().filter(user -> user.enabled() && user.role() == UserRole.ADMIN).count();
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        return accounts.values().stream().filter(user -> user.username().equals(username)).findFirst();
    }

    @Override
    public Optional<UserAccount> findById(long id) { return Optional.ofNullable(accounts.get(id)); }

    @Override
    public List<UserAccount> list() { return List.copyOf(accounts.values()); }

    @Override
    public UserAccount create(String username, String passwordHash, UserRole role) {
        if (findByUsername(username).isPresent()) {
            throw new IllegalStateException("Duplicate username");
        }
        var now = LocalDateTime.of(2026, 10, 21, 0, 0);
        var account = new UserAccount(nextId++, username, passwordHash, role, true, 0, now, now);
        accounts.put(account.id(), account);
        return account;
    }

    @Override
    public void updateAccess(long id, UserRole role, boolean enabled) {
        var user = accounts.get(id);
        accounts.put(id, new UserAccount(id, user.username(), user.passwordHash(), role, enabled,
                user.sessionVersion() + 1, user.createdAt(), user.updatedAt()));
    }

    @Override
    public void updatePassword(long id, String passwordHash) {
        var user = accounts.get(id);
        accounts.put(id, new UserAccount(id, user.username(), passwordHash, user.role(), user.enabled(),
                user.sessionVersion() + 1, user.createdAt(), user.updatedAt()));
    }
}
