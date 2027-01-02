package com.linkforge;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.dto.RegisterResponse;
import com.linkforge.exception.RegistrationException;
import com.linkforge.exception.RegistrationException.Reason;
import com.linkforge.repository.UserRepository;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

@SpringBootTest
class RegistrationIntegrationTests {

    private static final String PASSWORD = "🙂".repeat(18);
    private final String emailPrefix = "lf-v2-" + UUID.randomUUID();
    private final String destination = "https://example.test/v1/" + UUID.randomUUID();

    @Autowired
    private AuthService auth;

    @Autowired
    private UrlService urls;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoSpyBean
    private PasswordEncoder encoder;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM urls WHERE original_url = ?", destination);
        deleteFixtureUsers();
    }

    @Test
    void flywayAppliesV2AfterV1AndRegistrationPreservesExistingUrlRecords() {
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history
                WHERE success AND version IN ('1', '2') ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2");
        long ownerId = auth.register(request(email("link-owner"))).id();
        var link = urls.create(ownerId, destination);
        auth.register(request(email("new")));
        assertThat(urls.resolveOriginalUrl(link.shortCode()).toString()).isEqualTo(destination);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE original_url = ?", Long.class, destination))
                .isEqualTo(1L);
    }

    @Test
    void storesSaltedCost12HashesAndKeepsThemOutOfEntitySerialization() {
        String firstEmail = email("first");
        String secondEmail = email("second");
        var first = auth.register(request(firstEmail.toUpperCase(Locale.ROOT)));
        var second = auth.register(request(secondEmail));
        String firstHash = hashFor(first.id());
        String secondHash = hashFor(second.id());

        assertThat(first.id()).isPositive();
        assertThat(first.email()).isEqualTo(firstEmail);
        var row = users.findByEmail(firstEmail).orElseThrow();
        assertThat(row.getId()).isEqualTo(first.id());
        assertThat(row.getName()).isEqualTo(first.name());
        assertThat(row.getCreatedAt()).isEqualTo(first.createdAt());
        assertThat(firstHash.startsWith("$2a$12$")).isTrue();
        assertThat(firstHash.equals(PASSWORD)).isFalse();
        assertThat(firstHash.equals(secondHash)).isFalse();
        assertThat(encoder.matches(PASSWORD, firstHash)).isTrue();
        assertThat(encoder.matches(PASSWORD, secondHash)).isTrue();
        assertThat(mapper.readTree(mapper.writeValueAsString(row)).has("passwordHash")).isFalse();
    }

    @Test
    void databaseRejectsBothDuplicateAndNonNormalizedEmail() {
        String email = email("case");
        auth.register(request(email));
        assertThatThrownBy(() -> auth.register(request(email.toUpperCase(Locale.ROOT))))
                .isInstanceOfSatisfying(RegistrationException.class,
                        error -> assertThat(error.getReason()).isEqualTo(Reason.EMAIL_ALREADY_EXISTS));
        String copy = """
                INSERT INTO users (name, email, password_hash, created_at)
                SELECT name, ?, password_hash, created_at FROM users WHERE email = ?
                """;
        assertDatabaseConstraint(copy, email, email, "23505", "users_email_key");
        assertDatabaseConstraint(copy, email.toUpperCase(Locale.ROOT), email, "23514", "users_email_normalized_check");
        assertThat(countUsers(email)).isEqualTo(1L);
    }

    @Test
    void concurrentRegistrationProducesOneCommitAndOneDuplicateEmailError() throws Exception {
        String email = email("race");
        var bothPassedExistenceCheck = new CyclicBarrier(2);
        doAnswer(call -> {
            bothPassedExistenceCheck.await(15, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(encoder).encode(any());

        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> registerOrDuplicate(email));
            var second = workers.submit(() -> registerOrDuplicate(email.toUpperCase(Locale.ROOT)));
            List<Object> outcomes = List.of(first.get(25, TimeUnit.SECONDS), second.get(25, TimeUnit.SECONDS));
            assertThat(outcomes).filteredOn(RegisterResponse.class::isInstance).hasSize(1);
            assertThat(outcomes).filteredOn(Reason.EMAIL_ALREADY_EXISTS::equals).hasSize(1);
            assertThat(countUsers(email)).isEqualTo(1L);
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void unrelatedDatabaseIntegrityFailureRollsBackAndRemainsAnIntegrityFailure() {
        String email = email("integrity");
        doReturn("x".repeat(256)).when(encoder).encode(any());

        assertThatThrownBy(() -> auth.register(request(email)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(PSQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("22001"));
        assertThat(countUsers(email)).isZero();
    }

    @Test
    void fixtureCleanupPreservesAnUnrelatedRow() {
        String unrelated = "unrelated-" + UUID.randomUUID() + "@example.test";
        var other = auth.register(request(unrelated));
        try {
            String fixture = email("cleanup");
            auth.register(request(fixture));
            deleteFixtureUsers();
            assertThat(countUsers(fixture)).isZero();
            assertThat(users.findByEmail(unrelated).orElseThrow().getId()).isEqualTo(other.id());
        } finally {
            jdbc.update("DELETE FROM users WHERE id = ? AND email = ?", other.id(), unrelated);
        }
    }

    private void assertDatabaseConstraint(String sql, String candidate, String email, String state, String constraint) {
        assertThatThrownBy(() -> jdbc.update(sql, candidate, email))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(PSQLException.class, error -> {
                    assertThat(error.getSQLState()).isEqualTo(state);
                    assertThat(error.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
                });
    }

    private Object registerOrDuplicate(String email) {
        try {
            return auth.register(request(email));
        } catch (RegistrationException error) {
            return error.getReason();
        }
    }

    private String hashFor(long id) {
        return jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, id);
    }

    private long countUsers(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email);
    }

    private String email(String suffix) {
        return emailPrefix + "-" + suffix + "@example.test";
    }

    private static RegisterRequest request(String email) {
        return new RegisterRequest("  Example Person  ", email, PASSWORD);
    }

    private void deleteFixtureUsers() {
        jdbc.update("DELETE FROM users WHERE email LIKE ?", emailPrefix + "-%@example.test");
    }
}
