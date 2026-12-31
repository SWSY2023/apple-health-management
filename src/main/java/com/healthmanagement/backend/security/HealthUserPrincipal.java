package com.healthmanagement.backend.security;

import com.healthmanagement.backend.user.UserAccount;
import com.healthmanagement.backend.user.UserRole;
import java.io.Serial;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** Stores the account version in the session so account changes revoke old sessions. */
public final class HealthUserPrincipal implements UserDetails, CredentialsContainer {
    @Serial
    private static final long serialVersionUID = 1L;

    private final long id;
    private final String username;
    private final UserRole role;
    private final boolean enabled;
    private final long sessionVersion;
    private String password;

    public HealthUserPrincipal(UserAccount account) {
        id = account.id();
        username = account.username();
        role = account.role();
        enabled = account.enabled();
        sessionVersion = account.sessionVersion();
        password = account.passwordHash();
    }

    public long id() { return id; }
    public long sessionVersion() { return sessionVersion; }
    public UserRole role() { return role; }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return role == UserRole.ADMIN
                ? List.of(new SimpleGrantedAuthority("ROLE_ADMIN"), new SimpleGrantedAuthority("ROLE_VIEWER"))
                : List.of(new SimpleGrantedAuthority("ROLE_VIEWER"));
    }

    @Override
    public String getPassword() { return password; }

    @Override
    public String getUsername() { return username; }

    @Override
    public boolean isEnabled() { return enabled; }

    @Override
    public void eraseCredentials() { password = null; }

    @Override
    public String toString() {
        return "HealthUserPrincipal[id=" + id + ", username=" + username + ", credentials=REDACTED]";
    }
}
