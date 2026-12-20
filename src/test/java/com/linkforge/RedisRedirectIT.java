package com.linkforge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.linkforge.cache.RedirectCache;
import com.linkforge.dto.RegisterRequest;
import com.linkforge.repository.UrlRepository;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.redirect-cache.enabled=true", "app.redirect-cache.ttl-seconds=30",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.database=0",
        "spring.data.redis.connect-timeout=1s", "spring.data.redis.timeout=1s"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RedisRedirectIT {

    private final String fixture = UUID.randomUUID().toString().substring(0, 10);
    private final String destination = "https://example.test/" + fixture + "?query=a%2Fb";

    @MockitoSpyBean private UrlRepository repository;
    @MockitoSpyBean private RedirectCache cache;
    @Autowired private UrlService urls;
    @Autowired private AuthService accounts;
    @Autowired private AccessTokenService tokens;
    @Autowired private StringRedisTemplate redis;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Clock clock;
    @Autowired private PlatformTransactionManager transactions;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.configure(registry);
        String port = System.getenv("TEST_REDIS_PORT");
        if (port == null || port.isBlank()) {
            throw new IllegalStateException("RedisRedirectIT requires TEST_REDIS_PORT for a dedicated loopback Redis");
        }
        registry.add("spring.data.redis.port", () -> port);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM urls WHERE original_url = ?", destination);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", fixture + "-%@example.test");
        for (String prefix : new String[]{"Aa", "aA", "Ex", "Ra", "No", "Lg"}) {
            redis.delete(key(prefix + fixture));
        }
    }

    @Test
    void warmRedirectSkipsPostgresAndKeepsCaseAndOwnershipSeparate() throws Exception {
        long owner = user("owner");
        long other = user("other");
        String alias = "Aa" + fixture;
        String differentCase = "aA" + fixture;
        urls.create(owner, destination, alias);
        jdbc.update("INSERT INTO urls (short_code, original_url, created_at) VALUES (?, ?, now())",
                differentCase, destination);
        redirect(alias);
        redirect(alias);
        verify(repository, times(1)).findByShortCode(alias);
        redirect(differentCase);
        assertThat(redis.opsForValue().get(key(alias))).contains("urlId", "originalUrl", "expiresAt", "generation")
                .doesNotContain("owner", "password", "email");
        assertThat(redis.getExpire(key(alias), TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);
        assertThat(redis.hasKey(key(differentCase))).isTrue();
        assertThat(mvc.perform(delete("/api/v1/urls/" + alias).header("Authorization", bearer(other)))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(redis.hasKey(key(alias))).isTrue();

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            urls.deleteOwned(owner, alias);
            status.setRollbackOnly();
        });
        redirect(alias);
        verify(repository, times(1)).findByShortCode(alias);

        mvc.perform(delete("/api/v1/urls/" + alias).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());
        assertThat(redis.hasKey(key(alias))).isFalse();
        mvc.perform(get("/" + alias)).andExpect(status().isGone())
                .andExpect(jsonPath("$.errorCode").value("URL_DELETED")).andExpect(header().doesNotExist("Location"));
        redirect(differentCase);
    }

    @Test
    void shortenedTtlMalformedValuesAndOlderProcessGenerationFallBackSafely() throws Exception {
        long owner = user("owner");
        String alias = "Ex" + fixture;
        urls.create(owner, destination, alias, clock.instant().plusSeconds(12));
        redis.opsForValue().set(key(alias), "{broken", Duration.ofSeconds(30));
        redirect(alias);
        long shortened = redis.getExpire(key(alias), TimeUnit.MILLISECONDS);
        assertThat(shortened).isBetween(1L, 12_000L);

        var restarted = new RedirectCache(redis, Clock.systemUTC(), true, 30, "127.0.0.1", 6379, 0,
                Duration.ofMillis(200), Duration.ofMillis(200));
        assertThat(restarted.lookup(alias)).isNull();

        redis.expire(key(alias), Duration.ofMillis(10));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (Boolean.TRUE.equals(redis.hasKey(key(alias))) && System.nanoTime() < deadline) {
            TimeUnit.MILLISECONDS.sleep(10);
        }
        assertThat(redis.hasKey(key(alias))).isFalse();
        redirect(alias);
        verify(repository, times(2)).findByShortCode(alias);
        String absent = "No" + fixture;
        mvc.perform(get("/" + absent)).andExpect(status().isNotFound());
        assertThat(redis.hasKey(key(absent))).isFalse();
    }

    @Test
    void fillHoldingTheStripeCannotRepopulateAfterDeletionCommits() throws Exception {
        long owner = user("owner");
        String alias = "Ra" + fixture;
        urls.create(owner, destination, alias);
        var fillReady = new CountDownLatch(1);
        var continueFill = new CountDownLatch(1);
        doAnswer(call -> {
            fillReady.countDown();
            assertThat(continueFill.await(10, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(cache).store(eq(alias), any());
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var redirecting = workers.submit(() -> { redirect(alias); return null; });
                assertThat(fillReady.await(10, TimeUnit.SECONDS)).isTrue();
                var deleting = workers.submit(() -> { urls.deleteOwned(owner, alias); return null; });
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!cache.stripe(alias).hasQueuedThreads() && System.nanoTime() < deadline) {
                    TimeUnit.MILLISECONDS.sleep(5);
                }
                assertThat(cache.stripe(alias).hasQueuedThreads()).isTrue();
                continueFill.countDown();
                redirecting.get(10, TimeUnit.SECONDS);
                deleting.get(10, TimeUnit.SECONDS);
            } finally {
                continueFill.countDown();
            }
        }
        assertThat(redis.hasKey(key(alias))).isFalse();
        mvc.perform(get("/" + alias)).andExpect(status().isGone())
                .andExpect(jsonPath("$.errorCode").value("URL_DELETED"));
    }

    @Test
    void validHitSurvivesDatabaseLookupFailureWhileMissReturns503() throws Exception {
        long owner = user("owner");
        String alias = "Lg" + fixture;
        String miss = "No" + fixture;
        urls.create(owner, destination, alias);
        redirect(alias);
        var failure = new CannotGetJdbcConnectionException("fixture lookup unavailable");
        doThrow(failure).when(repository).findByShortCode(alias);
        doThrow(failure).when(repository).findByShortCode(miss);
        redirect(alias);
        verify(repository, times(1)).findByShortCode(alias);
        mvc.perform(get("/" + miss)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("DATABASE_UNAVAILABLE"));
        assertThat(redis.hasKey(key(miss))).isFalse();
    }

    private void redirect(String code) throws Exception {
        mvc.perform(get("/" + code)).andExpect(status().isFound())
                .andExpect(header().string("Location", destination)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
    }

    private long user(String name) {
        return accounts.register(new RegisterRequest("Redis Fixture", fixture + "-" + name + "@example.test",
                "test-only-redis-password")).id();
    }

    private String bearer(long owner) {
        return "Bearer " + tokens.issue(owner).accessToken();
    }

    private static String key(String code) {
        return "linkforge:redirect:v2:" + code;
    }
}

