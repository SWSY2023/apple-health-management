package com.healthmanagement.backend.user;

import static com.healthmanagement.backend.jooq.tables.AppUserLock.APP_USER_LOCK;
import static com.healthmanagement.backend.jooq.tables.AppUsers.APP_USERS;

import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class JooqUserRepository implements UserRepository {
    private final DSLContext dsl;

    public JooqUserRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void lockAccounts() {
        if (dsl.select(APP_USER_LOCK.ID).from(APP_USER_LOCK).where(APP_USER_LOCK.ID.eq((byte) 1))
                .forUpdate().fetchOne() == null) {
            throw new IllegalStateException("The account transaction lock is missing.");
        }
    }

    @Override
    public long countUsers() {
        return dsl.fetchCount(APP_USERS);
    }

    @Override
    public long countEnabledAdmins() {
        return dsl.fetchCount(APP_USERS, APP_USERS.ROLE.eq(UserRole.ADMIN.name()).and(APP_USERS.ENABLED.eq(true)));
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        return dsl.selectFrom(APP_USERS).where(APP_USERS.USERNAME.eq(username)).fetchOptional().map(this::account);
    }

    @Override
    public Optional<UserAccount> findById(long id) {
        return dsl.selectFrom(APP_USERS).where(APP_USERS.ID.eq(id)).fetchOptional().map(this::account);
    }

    @Override
    public List<UserAccount> list() {
        return dsl.selectFrom(APP_USERS).orderBy(APP_USERS.ID).fetch(this::account);
    }

    @Override
    public UserAccount create(String username, String passwordHash, UserRole role) {
        var created = dsl.insertInto(APP_USERS)
                .set(APP_USERS.USERNAME, username)
                .set(APP_USERS.PASSWORD_HASH, passwordHash)
                .set(APP_USERS.ROLE, role.name())
                .returningResult(APP_USERS.ID).fetchOne();
        if (created == null) {
            throw new IllegalStateException("Creating the user did not return an identifier.");
        }
        return findById(created.value1()).orElseThrow();
    }

    @Override
    public void updateAccess(long id, UserRole role, boolean enabled) {
        dsl.update(APP_USERS).set(APP_USERS.ROLE, role.name()).set(APP_USERS.ENABLED, enabled)
                .set(APP_USERS.SESSION_VERSION, APP_USERS.SESSION_VERSION.plus(1L))
                .where(APP_USERS.ID.eq(id)).execute();
    }

    @Override
    public void updatePassword(long id, String passwordHash) {
        dsl.update(APP_USERS).set(APP_USERS.PASSWORD_HASH, passwordHash)
                .set(APP_USERS.SESSION_VERSION, APP_USERS.SESSION_VERSION.plus(1L))
                .where(APP_USERS.ID.eq(id)).execute();
    }

    private UserAccount account(Record record) {
        return new UserAccount(record.get(APP_USERS.ID), record.get(APP_USERS.USERNAME),
                record.get(APP_USERS.PASSWORD_HASH), UserRole.valueOf(record.get(APP_USERS.ROLE)),
                record.get(APP_USERS.ENABLED), record.get(APP_USERS.SESSION_VERSION),
                record.get(APP_USERS.CREATED_AT), record.get(APP_USERS.UPDATED_AT));
    }
}
