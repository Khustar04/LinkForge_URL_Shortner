package com.linkforge;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import com.linkforge.util.ShortCodeGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class UrlLifecycleIntegrationTests {

    private static final String URLS = "/api/v1/urls";
    private static final Instant START = Instant.parse("2027-01-01T12:00:00Z");
    private static final AtomicReference<Instant> NOW = new AtomicReference<>(START);
    private final String fixture = "lifecycle-" + UUID.randomUUID();
    private final String suffix = fixture.substring(fixture.length() - 6);
    private final String destination = "https://example.test/" + fixture + "/";

    @TestBean(methodName = "adjustableClock")
    private Clock jwtClock;

    @Autowired private AuthService auth;
    @Autowired private AccessTokenService tokens;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private DataSource dataSource;
    @Autowired private UrlService service;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoSpyBean private ShortCodeGenerator generator;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    static Clock adjustableClock() {
        return new TestClock(ZoneOffset.UTC);
    }

    @BeforeEach
    void resetClock() {
        NOW.set(START);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM urls WHERE original_url LIKE ?", destination + "%");
        jdbc.update("DELETE FROM users WHERE email LIKE ?", fixture + "-%@example.test");
    }

    @Test
    void expiresOnDemandAtExactBoundaryAndKeepsExpiredMetadataVisibleUntilDeleted() throws Exception {
        long owner = register("owner");
        String token = bearer(owner);
        String alias = "event-" + suffix;
        String target = destination + "a%2Fb?q=a%2Bb#part";
        var request = Map.of("originalUrl", target, "customAlias", alias,
                "expiresAt", "2027-01-01T17:30:10.123456789+05:30", "deletedAt", START.toString(),
                "status", "DELETED", "ownerId", Long.MAX_VALUE);
        var result = postUrl(token, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value(alias))
                .andExpect(jsonPath("$.expiresAt").value("2027-01-01T12:00:10.123456Z"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.deletedAt").doesNotExist()).andReturn();
        assertThat(code(result)).isEqualTo(alias);
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, alias)).isEqualTo(owner);

        var withoutExpiration = new LinkedHashMap<String, Object>();
        withoutExpiration.put("originalUrl", destination + "ordinary");
        withoutExpiration.put("expiresAt", null);
        postUrl(token, withoutExpiration).andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").isEmpty()).andExpect(jsonPath("$.status").value("ACTIVE"));

        Instant expiration = Instant.parse("2027-01-01T12:00:10.123456Z");
        NOW.set(expiration.minusNanos(1));
        mvc.perform(get("/" + alias)).andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, target))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andExpect(content().string(""));

        NOW.set(expiration);
        lifecycleProblem(alias, "URL_EXPIRED");
        mvc.perform(get(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[?(@.status == 'EXPIRED')].shortCode").value(alias));

        mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        lifecycleProblem(alias, "URL_DELETED");
        problem(mvc.perform(get(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token)),
                404, "URL_NOT_FOUND", URLS + "/" + alias);
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, token).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1)).andExpect(jsonPath("$.content[0].status").value("ACTIVE"));
        assertThat(deletedAt(alias)).isEqualTo(expiration);
    }

    @Test
    void deletionRequiresTheOwnerAndRepeatsWithoutChangingTheTimestamp() throws Exception {
        long owner = register("owner");
        long other = register("other");
        String token = bearer(owner);
        String alias = code(postUrl(token, Map.of("originalUrl", destination + "owned"))
                .andExpect(status().isCreated()).andReturn());
        String legacy = "L" + suffix;
        jdbc.update("INSERT INTO urls (short_code, original_url, created_at) VALUES (?, ?, now())",
                legacy, destination + "legacy");
        problem(mvc.perform(delete(URLS + "/" + alias)), 401, "AUTHENTICATION_REQUIRED", URLS + "/" + alias)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        problem(mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, "Bearer fixture-invalid")),
                401, "INVALID_TOKEN", URLS + "/" + alias);
        problem(mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, bearer(Long.MAX_VALUE))),
                401, "INVALID_TOKEN", URLS + "/" + alias);
        problem(mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, bearer(other))
                        .param("ownerId", Long.toString(owner))),
                404, "URL_NOT_FOUND", URLS + "/" + alias);
        for (String unavailable : new String[]{legacy, "missing-" + suffix}) {
            problem(mvc.perform(delete(URLS + "/" + unavailable).header(HttpHeaders.AUTHORIZATION, token)),
                    404, "URL_NOT_FOUND", URLS + "/" + unavailable);
        }
        assertThat(deletedAt(alias)).isNull();
        assertThat(deletedAt(legacy)).isNull();
        mvc.perform(get("/" + legacy)).andExpect(status().isFound());
        mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        NOW.set(START.plusSeconds(15));
        mvc.perform(delete(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent());
        assertThat(deletedAt(alias)).isEqualTo(START);
        lifecycleProblem(alias, "URL_DELETED");
    }

    @Test
    void inactiveCodesStayOccupiedAndRandomRetriesKeepTheExpirationAndOwner() throws Exception {
        long owner = register("owner");
        String token = bearer(owner);
        String expired = "E" + suffix;
        String deleted = "D" + suffix;
        String random = "R" + suffix;
        postUrl(token, Map.of("originalUrl", destination + "expired", "customAlias", expired,
                "expiresAt", START.plusSeconds(2).toString())).andExpect(status().isCreated());
        postUrl(token, Map.of("originalUrl", destination + "deleted", "customAlias", deleted))
                .andExpect(status().isCreated());
        mvc.perform(delete(URLS + "/" + deleted).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent());
        NOW.set(START.plusSeconds(2));
        for (String inactive : new String[]{expired, deleted}) {
            problem(postUrl(token, Map.of("originalUrl", destination + "conflict", "customAlias", inactive)),
                    409, "ALIAS_ALREADY_EXISTS", URLS);
        }
        doReturn(expired, deleted, random).when(generator).generate();
        Instant newExpiration = START.plusSeconds(60);
        postUrl(token, Map.of("originalUrl", destination + "retry", "expiresAt", newExpiration.toString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.shortCode").value(random))
                .andExpect(jsonPath("$.expiresAt").value(newExpiration.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, random)).isEqualTo(owner);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM urls WHERE short_code = ?", java.sql.Timestamp.class, random)
                .toInstant()).isEqualTo(newExpiration);
    }

    @Test
    void rejectsPastAndEqualExpirationWithoutInserting() throws Exception {
        String token = bearer(register("owner"));
        for (Instant invalid : new Instant[]{START.minusSeconds(1), START}) {
            problem(postUrl(token, Map.of("originalUrl", destination + "invalid", "expiresAt", invalid.toString())),
                    400, "INVALID_EXPIRATION", URLS);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE original_url = ?", Long.class,
                destination + "invalid")).isZero();
    }

    @Test
    void overlappingDeletionsKeepTheTimestampFromTheFirstUpdate() throws Exception {
        long owner = register("owner");
        String token = bearer(owner);
        String alias = code(postUrl(token, Map.of("originalUrl", destination + "concurrent"))
                .andExpect(status().isCreated()).andReturn());
        var workers = Executors.newSingleThreadExecutor();
        var competingDelete = new AtomicReference<Future<MvcResult>>();
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                service.deleteOwned(owner, alias);
                NOW.set(START.plusSeconds(1));
                competingDelete.set(workers.submit(() -> mvc.perform(delete(URLS + "/" + alias)
                        .header(HttpHeaders.AUTHORIZATION, token)).andReturn()));
                awaitCompetingUpdate();
            });
            assertThat(competingDelete.get().get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(204);
            assertThat(deletedAt(alias)).isEqualTo(START);
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void awaitCompetingUpdate() {
        String sql = """
                SELECT EXISTS (SELECT FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                    AND lower(query) LIKE 'update urls%')
                """;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            do {
                try (var result = statement.executeQuery(sql)) {
                    if (result.next() && result.getBoolean(1)) {
                        return;
                    }
                }
            } while (System.nanoTime() < deadline);
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
        throw new AssertionError("The competing delete did not reach the row lock");
    }

    private Instant deletedAt(String alias) {
        var timestamp = jdbc.queryForObject("SELECT deleted_at FROM urls WHERE short_code = ?",
                java.sql.Timestamp.class, alias);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private long register(String name) {
        return auth.register(new RegisterRequest("Lifecycle Fixture", fixture + "-" + name + "@example.test",
                "fixture-passphrase-only")).id();
    }

    private String bearer(long owner) {
        return "Bearer " + tokens.issue(owner).accessToken();
    }

    private ResultActions postUrl(String token, Map<String, ?> body) throws Exception {
        return mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private String code(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString()).get("shortCode").asString();
    }

    private void lifecycleProblem(String alias, String error) throws Exception {
        problem(mvc.perform(get("/" + alias)), 410, error, "/" + alias)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(content().string(not(containsString(destination))));
    }

    private static ResultActions problem(ResultActions result, int status, String error, String path) throws Exception {
        return result.andExpect(status().is(status)).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value(error)).andExpect(jsonPath("$.instance").value(path));
    }

    private static final class TestClock extends Clock {
        private final ZoneId zone;

        private TestClock(ZoneId zone) {
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new TestClock(zone);
        }

        @Override
        public Instant instant() {
            return NOW.get();
        }
    }
}
