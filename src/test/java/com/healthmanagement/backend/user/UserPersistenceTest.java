package com.healthmanagement.backend.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healthmanagement.backend.persistence.MySqlTestDatabase;
import com.healthmanagement.backend.security.HealthSecurityProperties;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

/** Opt-in MySQL integration tests. Application tables in the dedicated test schema are reset. */
@EnabledIfEnvironmentVariable(named = "HEALTH_TEST_DB_URL", matches = ".+")
class UserPersistenceTest {
    private static final String INITIAL_PASSWORD = "initial-password-123";
    private AnnotationConfigApplicationContext context;
    private UserManagementService service;
    private UserRepository repository;
    private PasswordEncoder encoder;
    private HealthUserPrincipal admin;

    @BeforeEach
    void initializeIsolatedDatabase() throws Exception {
        var dataSource = MySqlTestDatabase.reset();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.register(PersistenceConfiguration.class);
        context.refresh();
        service = context.getBean(UserManagementService.class);
        repository = context.getBean(UserRepository.class);
        encoder = context.getBean(PasswordEncoder.class);
        service.bootstrap(properties(INITIAL_PASSWORD));
        admin = (HealthUserPrincipal) service.loadUserByUsername("admin");
    }

    @AfterEach
    void closeContext() {
        if (context != null) context.close();
    }

    @Test
    void realMysqlBootstrapsBcryptOnlyOnceAndPreservesChangedPassword() {
        var first = repository.findById(admin.id()).orElseThrow();
        assertTrue(encoder.matches(INITIAL_PASSWORD, first.passwordHash()));
        assertNotEquals(INITIAL_PASSWORD, first.passwordHash());
        service.changePassword(admin, new UserDtos.ChangePasswordRequest(INITIAL_PASSWORD, "changed-password-123"));
        String savedHash = repository.findById(admin.id()).orElseThrow().passwordHash();

        service.bootstrap(properties("different-env-password-123"));

        assertEquals(1, repository.countUsers());
        var afterRestart = repository.findByUsername("admin").orElseThrow();
        assertEquals(savedHash, afterRestart.passwordHash());
        assertTrue(encoder.matches("changed-password-123", afterRestart.passwordHash()));
        assertEquals(1, afterRestart.sessionVersion());
        assertFalse(service.isCurrentSession(admin));
    }

    @Test
    void jooqPersistsGeneratedIdentifiersEnabledRolesAndSessionVersions() {
        var viewer = service.create(admin, new UserDtos.CreateUserRequest("Reader", "reader-password-123", UserRole.VIEWER));
        var persisted = repository.findByUsername("reader").orElseThrow();
        var oldSession = (HealthUserPrincipal) service.loadUserByUsername("reader");
        assertEquals(viewer.id(), persisted.id());
        assertEquals(UserRole.VIEWER, persisted.role());
        assertTrue(persisted.enabled());
        assertTrue(encoder.matches("reader-password-123", persisted.passwordHash()));
        assertTrue(persisted.createdAt() != null && persisted.updatedAt() != null);

        service.updateAccess(admin, viewer.id(), new UserDtos.UpdateAccessRequest(UserRole.ADMIN, false));

        var changed = repository.findById(viewer.id()).orElseThrow();
        assertEquals(UserRole.ADMIN, changed.role());
        assertFalse(changed.enabled());
        assertEquals(1, changed.sessionVersion());
        assertFalse(service.isCurrentSession(oldSession));
        assertEquals(2, service.list(admin).size());
        assertEquals(HttpStatus.CONFLICT, assertThrows(UserManagementException.class,
                () -> service.create(admin, new UserDtos.CreateUserRequest("READER", "new-password-123", UserRole.VIEWER))).status());
    }

    @Test
    void accountWriteAndSessionRevocationRollBackWithTheSpringTransaction() {
        var transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        String originalHash = repository.findById(admin.id()).orElseThrow().passwordHash();
        assertThrows(IllegalStateException.class, () -> transactions.executeWithoutResult(status -> {
            repository.lockAccounts();
            repository.updatePassword(admin.id(), encoder.encode("changed-password-123"));
            repository.create("rollback-user", encoder.encode("rollback-password-123"), UserRole.VIEWER);
            throw new IllegalStateException("Abort after account writes");
        }));

        assertEquals(originalHash, repository.findById(admin.id()).orElseThrow().passwordHash());
        assertEquals(1, repository.countUsers());
        assertTrue(service.isCurrentSession(admin));
    }

    @Test
    void concurrentAdminDemotionsCannotRemoveEveryAdministrator() throws Exception {
        var second = service.create(admin, new UserDtos.CreateUserRequest("second-admin", "second-password-123", UserRole.ADMIN));
        var secondPrincipal = (HealthUserPrincipal) service.loadUserByUsername(second.username());
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstAttempt = executor.submit(() -> demoteSelf(admin, ready, start));
            var secondAttempt = executor.submit(() -> demoteSelf(secondPrincipal, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(1, firstAttempt.get(15, TimeUnit.SECONDS) + secondAttempt.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, repository.countEnabledAdmins());
    }

    private int demoteSelf(HealthUserPrincipal actor, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        try {
            service.updateAccess(actor, actor.id(), new UserDtos.UpdateAccessRequest(UserRole.VIEWER, true));
            return 1;
        } catch (UserManagementException exception) {
            assertEquals(HttpStatus.CONFLICT, exception.status());
            return 0;
        }
    }

    private HealthSecurityProperties properties(String password) {
        return new HealthSecurityProperties("admin", password,
                List.of("http://localhost:5173"));
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class PersistenceConfiguration {
        @Bean
        DSLContext dslContext(DataSource source) {
            return DSL.using(new TransactionAwareDataSourceProxy(source), SQLDialect.MYSQL);
        }
        @Bean
        UserRepository repository(DSLContext dsl) { return new JooqUserRepository(dsl); }
        @Bean
        PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(4); }
        @Bean
        UserManagementService userService(UserRepository repository, PasswordEncoder encoder) {
            return new UserManagementService(repository, encoder);
        }
        @Bean
        PlatformTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
    }
}
