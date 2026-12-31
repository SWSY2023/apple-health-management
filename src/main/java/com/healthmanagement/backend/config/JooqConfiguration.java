package com.healthmanagement.backend.config;

import javax.sql.DataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

@Configuration
public class JooqConfiguration {
    @Bean
    DSLContext dslContext(DataSource dataSource) {
        // jOOQ must reuse Spring's transaction-bound connection for ingestion and account locks.
        return DSL.using(new TransactionAwareDataSourceProxy(dataSource), SQLDialect.MYSQL,
                new Settings().withRenderSchema(false).withExecuteLogging(false));
    }
}
