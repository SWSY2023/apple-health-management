package com.healthmanagement.backend.user;

import java.util.List;
import java.util.Optional;

public interface UserRepository {
    void lockAccounts();
    long countUsers();
    long countEnabledAdmins();
    Optional<UserAccount> findByUsername(String username);
    Optional<UserAccount> findById(long id);
    List<UserAccount> list();
    UserAccount create(String username, String passwordHash, UserRole role);
    void updateAccess(long id, UserRole role, boolean enabled);
    void updatePassword(long id, String passwordHash);
}
