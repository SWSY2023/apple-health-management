package com.healthmanagement.backend;

import org.jooq.Constants;
import org.jooq.tools.JooqLogger;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class HealthManagementApplication {
    static void main(String[] args) {
        System.setProperty("org.jooq.no-logo", "true");
        System.setProperty("org.jooq.no-tips", "true");

        SpringApplication.run(HealthManagementApplication.class, args);

        JooqLogger jooqLogger = JooqLogger.getLogger(Constants.class);
        jooqLogger.info("🐬 jooq Version: " + Constants.VERSION);
    }
}
