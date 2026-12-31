package com.healthmanagement.backend.user;

import com.healthmanagement.backend.security.HealthSecurityProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class AdminUserBootstrap implements ApplicationRunner {
    private final UserManagementService users;
    private final HealthSecurityProperties properties;

    public AdminUserBootstrap(UserManagementService users, HealthSecurityProperties properties) {
        this.users = users;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        users.bootstrap(properties);
    }
}
