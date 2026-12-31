package com.healthmanagement.backend.setup;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Provisions a new application database without starting the web application. */
public final class DatabaseInitializer {
    private static final Set<String> SYSTEM_SCHEMAS = Set.of(
            "mysql", "information_schema", "performance_schema", "sys");
    private static final Set<String> CONNECTION_IDENTITY_PARAMETERS = Set.of(
            "user", "username", "password", "password1", "password2", "password3",
            "database", "databasename", "dbname");
    private static final String SUPPORTED_MYSQL_VERSIONS = "MySQL 8.4 LTS or 9.x";
    private static final Set<String> APPLICATION_TABLES = Set.of(
            "app_users", "app_user_lock", "health_samples", "legacy_daily_measurements",
            "health_ingestion_lock", "apple_import_runs", "apple_health_records", "apple_workouts",
            "apple_workout_route_points", "apple_activity_summaries", "apple_dataset_summary");

    private DatabaseInitializer() {}

    public static void main(String[] args) {
        try {
            if (args.length != 1 || (!"check".equals(args[0]) && !"init".equals(args[0]))) {
                throw new ConfigurationException("Usage: database.sh [check|init]");
            }
            DatabaseConfiguration configuration = DatabaseConfiguration.fromEnvironment();
            if ("init".equals(args[0])) {
                initialize(configuration);
            } else if (!check(configuration)) {
                System.exit(1);
            }
        } catch (ConfigurationException exception) {
            System.err.println("Database configuration error: " + exception.getMessage());
            System.exit(2);
        } catch (SQLException exception) {
            // Driver messages may include URLs, usernames, passwords, or server details.
            System.err.println("Database operation failed. Check connectivity, credentials, and schema permissions."
                    + " SQL state: " + safeSqlState(exception.getSQLState())
                    + "; vendor code: " + exception.getErrorCode() + ".");
            System.exit(1);
        } catch (RuntimeException exception) {
            System.err.println("Database initialization failed. Review the target schema and DDL permissions."
                    + " MySQL may have committed some statements. Use a fresh schema to retry.");
            System.exit(1);
        }
    }

    private static void initialize(DatabaseConfiguration configuration) throws SQLException {
        try (Connection server = connect(configuration.serverUrl(), configuration)) {
            verifyServerVersion(server);
            String schema = configuration.schema();
            // MySQL releases this advisory lock when the connection closes, including after errors.
            if (count(server, "SELECT GET_LOCK(?, 0)", schema) != 1) {
                throw new ConfigurationException("Another initialization is running for " + schema + ".");
            }
            if (!schemaExists(server, schema)) {
                try (Statement statement = server.createStatement()) {
                    // The identifier has already passed the strict ASCII identifier check.
                    statement.executeUpdate("CREATE DATABASE IF NOT EXISTS `" + schema
                            + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin");
                }
            }
            server.setCatalog(schema);
            Set<String> tables = schemaObjects(server, schema);
            if (tables.isEmpty()) {
                ScriptUtils.executeSqlScript(server, new EncodedResource(
                        new ClassPathResource("db/init.sql"), StandardCharsets.UTF_8));
                System.out.println("Database initialized: " + schema + ".");
            } else if (isInitialized(server, tables)) {
                System.out.println("Database already initialized: " + schema + ".");
            } else {
                throw new ConfigurationException("The target schema contains objects but is missing application"
                        + " tables or seed rows. Choose an empty schema or review the existing database.");
            }
        }
    }

    /** Performs SELECT queries only; it never creates schemas, tables, or history rows. */
    private static boolean check(DatabaseConfiguration configuration) throws SQLException {
        try (Connection server = connect(configuration.serverUrl(), configuration)) {
            server.setReadOnly(true);
            verifyServerVersion(server);
            if (!schemaExists(server, configuration.schema())) {
                System.out.println("Database schema is absent: " + configuration.schema()
                        + ". Run ./scripts/database.sh init.");
                return false;
            }
            server.setCatalog(configuration.schema());
            boolean initialized = isInitialized(server, schemaObjects(server, configuration.schema()));
            System.out.println("Database schema: " + configuration.schema() + (initialized
                    ? "; application tables and seed rows are present."
                    : "; application tables or seed rows are missing. Run ./scripts/database.sh init on an empty schema."));
            return initialized;
        }
    }

    private static Connection connect(String url, DatabaseConfiguration configuration) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", configuration.username());
        properties.setProperty("password", configuration.password());
        properties.setProperty("connectTimeout", "10000");
        properties.setProperty("socketTimeout", "10000");
        return DriverManager.getConnection(url, properties);
    }

    private static void verifyServerVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT VERSION()")) {
            rows.next();
            String version = rows.getString(1);
            if (!"MySQL".equals(connection.getMetaData().getDatabaseProductName())
                    || version == null || !version.matches("(?:8\\.4\\.[0-9]+|9\\.[0-9]+\\.[0-9]+)(?:[-+].*)?")) {
                throw new ConfigurationException(SUPPORTED_MYSQL_VERSIONS
                        + " is required; no database changes were made.");
            }
            String majorMinor = version.replaceFirst("^([0-9]+\\.[0-9]+).*", "$1");
            System.out.println("MySQL " + majorMinor + " verified.");
        }
    }

    private static boolean schemaExists(Connection connection, String schema) throws SQLException {
        return count(connection, "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name = ?", schema) > 0;
    }

    private static Set<String> schemaObjects(Connection connection, String schema) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = ?")) {
            statement.setString(1, schema);
            try (ResultSet rows = statement.executeQuery()) {
                Set<String> tables = new HashSet<>();
                while (rows.next()) {
                    tables.add(rows.getString(1));
                }
                return tables;
            }
        }
    }

    private static boolean isInitialized(Connection connection, Set<String> tables) throws SQLException {
        if (!tables.containsAll(APPLICATION_TABLES)) {
            return false;
        }
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(
                        "SELECT EXISTS (SELECT 1 FROM app_user_lock WHERE id = 1)"
                                + " AND EXISTS (SELECT 1 FROM health_ingestion_lock WHERE id = 1)")) {
            return rows.next() && rows.getBoolean(1);
        }
    }

    private static long count(Connection connection, String query, String schema) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, schema);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    private static String safeSqlState(String sqlState) {
        return sqlState != null && sqlState.matches("[A-Za-z0-9]{5}") ? sqlState : "unavailable";
    }

    private record DatabaseConfiguration(String serverUrl, String schema, String username, String password) {
        static DatabaseConfiguration fromEnvironment() {
            String databaseUrl = requiredEnvironment("DB_URL");
            String username = requiredEnvironment("DB_USERNAME");
            String password = requiredEnvironment("DB_PASSWORD");
            try {
                if (!databaseUrl.startsWith("jdbc:mysql://")) {
                    throw new ConfigurationException("DB_URL must be a single-host jdbc:mysql:// URL.");
                }
                URI uri = new URI(databaseUrl.substring("jdbc:".length()));
                if (!"mysql".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                        || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
                    throw new ConfigurationException("DB_URL must specify one MySQL host without embedded credentials.");
                }
                String path = uri.getRawPath();
                if (path == null || !path.matches("/[A-Za-z_][A-Za-z0-9_]{0,63}")) {
                    throw new ConfigurationException("DB_URL must name one schema using 1-64 ASCII letters, digits,"
                            + " or underscores; the first character must be a letter or underscore.");
                }
                String schema = path.substring(1);
                if (SYSTEM_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))) {
                    throw new ConfigurationException("DB_URL must target an application schema, not a MySQL system schema.");
                }
                String query = uri.getRawQuery();
                if (query != null) {
                    for (String parameter : query.split("&")) {
                        String key = URLDecoder.decode(parameter.split("=", 2)[0], StandardCharsets.UTF_8)
                                .toLowerCase(Locale.ROOT);
                        if (CONNECTION_IDENTITY_PARAMETERS.contains(key)) {
                            throw new ConfigurationException("Use DB_USERNAME and DB_PASSWORD for credentials;"
                                    + " DB_URL query parameters cannot override credentials or the schema.");
                        }
                    }
                }
                String serverUrl = "jdbc:mysql://" + uri.getRawAuthority() + "/"
                        + (query == null ? "" : "?" + query);
                return new DatabaseConfiguration(serverUrl, schema, username, password);
            } catch (URISyntaxException | IllegalArgumentException exception) {
                if (exception instanceof ConfigurationException configurationException) {
                    throw configurationException;
                }
                throw new ConfigurationException("DB_URL is not a valid MySQL JDBC URL.");
            }
        }

        private static String requiredEnvironment(String key) {
            String value = System.getenv(key);
            if (value == null || value.isBlank()) {
                throw new ConfigurationException(key + " must be configured in .env or the environment.");
            }
            return value;
        }
    }

    private static final class ConfigurationException extends IllegalArgumentException {
        ConfigurationException(String message) {
            super(message);
        }
    }
}
