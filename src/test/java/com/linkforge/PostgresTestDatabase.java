package com.linkforge;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.postgresql.Driver;
import org.postgresql.PGProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;

final class PostgresTestDatabase {

    private static final String TEST_SIGNING_KEY = testSigningKey();
    private static final String TEST_DATABASE = "linkforge_test_db";
    private static final Pattern TEST_URL = Pattern.compile(
            "jdbc:postgresql://(?:[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:]+\\])(?::[0-9]{1,5})?/" + TEST_DATABASE);

    private PostgresTestDatabase() {
    }

    static void configure(DynamicPropertyRegistry properties) {
        configure(properties, System.getenv());
        properties.add("jwt.secret-base64", () -> TEST_SIGNING_KEY);
    }

    private static String testSigningKey() {
        String ciKey = System.getenv("TEST_JWT_SECRET_BASE64");
        if (ciKey != null && !ciKey.isBlank()) {
            return ciKey;
        }
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    static void configure(DynamicPropertyRegistry properties, Map<String, String> environment) {
        String testUrl = environment.get("TEST_DB_URL");
        String username = environment.get("TEST_DB_USERNAME");
        String password = environment.get("TEST_DB_PASSWORD");
        if (testUrl == null && username == null && password == null) {
            if (!DockerClientFactory.instance().isDockerAvailable()) {
                throw new IllegalStateException(
                        "Start Docker for PostgreSQL integration tests or set all three TEST_DB_* variables.");
            }
            // Keep PostgreSQL alive between Flyway's and Hikari's connections.
            register(properties, "jdbc:tc:postgresql:18.7-alpine:///" + TEST_DATABASE + "?TC_DAEMON=true",
                    "test", "test");
            return;
        }

        if (testUrl == null || testUrl.isBlank() || username == null || username.isBlank()
                || password == null || password.isBlank()) {
            throw new IllegalArgumentException("Set TEST_DB_URL, TEST_DB_USERNAME and TEST_DB_PASSWORD together.");
        }
        if (!TEST_URL.matcher(testUrl).matches()) {
            throw new IllegalArgumentException("TEST_DB_URL must point to the dedicated linkforge_test_db database.");
        }
        String developmentUrl = environment.get("DB_URL");
        var developmentProperties = developmentUrl == null ? null : Driver.parseURL(developmentUrl, null);
        if (developmentProperties != null && TEST_DATABASE.equals(PGProperty.PG_DBNAME.get(developmentProperties))) {
            throw new IllegalArgumentException("DB_URL must use a different database name from TEST_DB_URL.");
        }
        if (Objects.equals(username, environment.get("DB_USERNAME"))) {
            throw new IllegalArgumentException("TEST_DB_USERNAME must be different from DB_USERNAME.");
        }
        register(properties, testUrl, username, password);
    }

    private static void register(DynamicPropertyRegistry properties, String url, String username, String password) {
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> username);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.url", () -> url);
        properties.add("spring.flyway.user", () -> username);
        properties.add("spring.flyway.password", () -> password);
    }
}
