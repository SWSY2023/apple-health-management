package com.healthmanagement.backend.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Properties;
import javax.sql.DataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public final class MySqlTestDatabase {
    private MySqlTestDatabase() {}

    public static DataSource reset() throws SQLException {
        String url = System.getenv("HEALTH_TEST_DB_URL");
        if (!url.matches("jdbc:mysql://[^/]+/health_management_test(?:\\?.*)?")) {
            throw new IllegalArgumentException("Tests only accept a dedicated schema named health_management_test");
        }
        var dataSource = new DriverManagerDataSource(url,
                System.getenv("HEALTH_TEST_DB_USERNAME"), System.getenv("HEALTH_TEST_DB_PASSWORD"));
        var connectionProperties = new Properties();
        connectionProperties.setProperty("preserveInstants", "false");
        connectionProperties.setProperty("useAffectedRows", "true");
        dataSource.setConnectionProperties(connectionProperties);
        try (var connection = dataSource.getConnection();
                var statement = connection.createStatement()) {
            assertEquals("MySQL", connection.getMetaData().getDatabaseProductName());
            assertEquals("health_management_test", connection.getCatalog());
            statement.executeUpdate("""
                    DROP TABLE IF EXISTS apple_workout_route_points, apple_workouts, apple_activity_summaries,
                        apple_health_records, apple_import_runs, apple_dataset_summary,
                        health_samples, legacy_daily_measurements, health_ingestion_lock, app_users, app_user_lock
                    """);
        }
        var schema = new ResourceDatabasePopulator(new ClassPathResource("db/init.sql"));
        schema.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        schema.execute(dataSource);
        return dataSource;
    }
}
