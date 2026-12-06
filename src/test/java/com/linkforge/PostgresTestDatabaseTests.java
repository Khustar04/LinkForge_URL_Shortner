package com.linkforge;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class PostgresTestDatabaseTests {

    private static final String TEST_URL = "jdbc:postgresql://localhost:5432/linkforge_test_db";
    private static final String TEST_USERNAME = "test-role";
    private static final String TEST_PASSWORD = "fixture-with-no-database";

    @Test
    void rejectsPartialTestSettingsBeforeSelectingDockerOrRegisteringProperties() {
        assertRejected(Map.of("TEST_DB_USERNAME", TEST_USERNAME), "Set TEST_DB_URL");
    }

    @Test
    void rejectsADevelopmentDatabaseAndJdbcOptions() {
        var settings = testSettings();
        settings.put("TEST_DB_URL", "jdbc:postgresql://localhost:5432/linkforge_db");
        assertRejected(settings, "dedicated linkforge_test_db");
        settings.put("TEST_DB_URL", TEST_URL + "?options=fixture");
        assertRejected(settings, "dedicated linkforge_test_db");
    }

    @Test
    void rejectsDevelopmentDatabaseNameEvenThroughAnotherHostAlias() {
        var settings = testSettings();
        settings.put("DB_URL", "jdbc:postgresql://127.0.0.1:5432/linkforge_test_db");
        assertRejected(settings, "different database name");
    }

    @Test
    void rejectsTheDevelopmentRole() {
        var settings = testSettings();
        settings.put("DB_USERNAME", TEST_USERNAME);
        assertRejected(settings, "different from DB_USERNAME");
    }

    @Test
    void registersOnlyTestCredentialsForJpaAndFlyway() {
        var settings = testSettings();
        settings.put("DB_URL", "jdbc:postgresql://localhost:5432/linkforge_db");
        settings.put("DB_USERNAME", "development-role");
        Map<String, Supplier<Object>> registered = new HashMap<>();
        PostgresTestDatabase.configure(registered::put, settings);

        assertThat(registered.get("spring.datasource.url").get()).isEqualTo(TEST_URL);
        assertThat(registered.get("spring.datasource.username").get()).isEqualTo(TEST_USERNAME);
        assertThat(registered.get("spring.datasource.password").get()).isEqualTo(TEST_PASSWORD);
        assertThat(registered.get("spring.flyway.url").get()).isEqualTo(TEST_URL);
        assertThat(registered.get("spring.flyway.user").get()).isEqualTo(TEST_USERNAME);
        assertThat(registered.get("spring.flyway.password").get()).isEqualTo(TEST_PASSWORD);
    }

    private static Map<String, String> testSettings() {
        return new HashMap<>(Map.of("TEST_DB_URL", TEST_URL, "TEST_DB_USERNAME", TEST_USERNAME,
                "TEST_DB_PASSWORD", TEST_PASSWORD));
    }

    private static void assertRejected(Map<String, String> settings, String diagnostic) {
        Map<String, Supplier<Object>> registered = new HashMap<>();
        assertThatIllegalArgumentException().isThrownBy(() -> PostgresTestDatabase.configure(registered::put, settings))
                .withMessageContaining(diagnostic);
        assertThat(registered).isEmpty();
    }
}
