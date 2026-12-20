package com.linkforge;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.repository.UrlRepository;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.service.LoginService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.rate-limit.enabled=true", "app.rate-limit.window-seconds=15",
        "app.rate-limit.login=1", "app.rate-limit.create=1", "app.rate-limit.redirect=3",
        "app.rate-limit.details=1", "app.rate-limit.delete=1", "app.rate-limit.list=1",
        "app.redirect-cache.enabled=true", "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.database=0", "spring.data.redis.timeout=1s", "spring.data.redis.connect-timeout=1s"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RateLimitIT {
    private static final String URLS = "/api/v1/urls";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String PREFIX = "linkforge:ratelimit:v1:";
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final String peer = "2001:db8:" + suffix.substring(0, 4) + ":" + suffix.substring(4) + "::1";
    private final String ip = ":ip:20010db8" + suffix + "0000000000000001";
    private final String destination = "https://example.test/" + suffix;
    private final List<String> keys = new ArrayList<>();

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService accounts;
    @Autowired AccessTokenService tokens;
    @MockitoSpyBean UrlRepository urls;
    @MockitoSpyBean LoginService login;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.configure(registry);
        String port = System.getenv("TEST_REDIS_PORT");
        if (port == null || port.isBlank()) {
            throw new IllegalStateException("Provide TEST_REDIS_PORT for dedicated Redis");
        }
        registry.add("spring.data.redis.port", () -> port);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM urls WHERE original_url = ?", destination);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", suffix + "-%@example.test");
        keys.add(PREFIX + "login" + ip);
        keys.add(PREFIX + "redirect" + ip);
        redis.delete(keys);
    }

    @Test
    void malformedLoginConsumesQuotaAndRejectionSkipsAuthentication() throws Exception {
        mvc.perform(post(LOGIN).with(r -> { r.setRemoteAddr(peer); return r; })
                .contentType("application/json").content("{")).andExpect(status().isBadRequest());
        String key = PREFIX + "login" + ip;
        long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
        assertThat(ttl).isBetween(1L, 15000L);
        mvc.perform(post(LOGIN + "?q=2").with(r -> { r.setRemoteAddr(peer); return r; })
                .header("X-Forwarded-For", "192.0.2.1").contentType("application/json").content("{}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.instance").value(LOGIN));
        verifyNoInteractions(login);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, ttl);
        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
    }

    @Test
    void invalidStateFailsClosedAndExpiresWhilePublicReadsContinue() throws Exception {
        String key = PREFIX + "login" + ip;
        redis.opsForValue().set(key, "1");
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(LOGIN).with(r -> { r.setRemoteAddr(peer); return r; })
                    .contentType("application/json").content("{}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value("RATE_LIMITER_UNAVAILABLE"));
        }
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();
        redis.opsForValue().set(PREFIX + "redirect" + ip, "bad", Duration.ofSeconds(10));
        mvc.perform(get("/" + suffix).with(r -> { r.setRemoteAddr(peer); return r; }))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("URL_NOT_FOUND"));
    }

    @Test
    void concurrentRedirectsShareOneQuotaAndDoNotReachTheRepositoryAfterExhaustion() throws Exception {
        try (var pool = Executors.newFixedThreadPool(6)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String path = "/" + suffix + i;
                results.add(pool.submit(() -> mvc.perform(get(path).with(r -> {
                    r.setRemoteAddr(peer);
                    return r;
                })).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get(10, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsOnly(404, 429);
            assertThat(statuses.stream().filter(status -> status == 404)).hasSize(3);
        }
        verify(urls, times(3)).findByShortCode(anyString());
        String key = PREFIX + "redirect" + ip;
        assertThat(redis.opsForValue().get(key)).isEqualTo("3");
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();
        redis.expire(key, Duration.ofMillis(50));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (redis.hasKey(key) && System.nanoTime() < end) {
            TimeUnit.MILLISECONDS.sleep(10);
        }
        mvc.perform(get("/" + suffix).with(r -> { r.setRemoteAddr(peer); return r; }))
                .andExpect(status().isNotFound());
        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
    }

    @Test
    void verifiedUserQuotasAreIndependentAndPreserveOwnership() throws Exception {
        long a = user("a");
        long b = user("b");
        String body = "{\"originalUrl\":\"" + destination + "\",\"customAlias\":\"" + suffix + "\"}";
        mvc.perform(post(URLS).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(URLS).header("Authorization", "Bearer invalid").contentType("application/json")
                .content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(URLS).header("Authorization", bearer(a)).contentType("application/json").content(body))
                .andExpect(status().isCreated());
        mvc.perform(post(URLS + "?userId=" + b).header("Authorization", bearer(a))
                .contentType("application/json").content(body)).andExpect(status().isTooManyRequests());
        mvc.perform(post(URLS).header("Authorization", bearer(b)).contentType("application/json").content(body))
                .andExpect(status().isConflict());
        mvc.perform(get(URLS + "/" + suffix).header("Authorization", bearer(b))).andExpect(status().isNotFound());
        mvc.perform(delete(URLS + "/" + suffix).header("Authorization", bearer(b))).andExpect(status().isNotFound());
        mvc.perform(get(URLS + "/another").header("Authorization", bearer(b))).andExpect(status().isTooManyRequests());
        mvc.perform(delete(URLS + "/another").header("Authorization", bearer(b))).andExpect(status().isTooManyRequests());
        mvc.perform(get(URLS).header("Authorization", bearer(b))).andExpect(status().isOk());
        mvc.perform(get(URLS + "?page=1").header("Authorization", bearer(b))).andExpect(status().isTooManyRequests());
        mvc.perform(get(URLS + "/" + suffix).header("Authorization", bearer(a))).andExpect(status().isOk());
    }

    @Test
    void luaReportsRemainingBudgetWithoutMovingTheDeadline() {
        String key = PREFIX + "login" + ip;
        var script = RedisScript.of(new ClassPathResource("redis/consume.lua"), List.class);
        List<?> first = redis.execute(script, List.of(key), "2", "10000");
        assertThat(first).isEqualTo(List.of(1L, 1L, 10000L));
        long deadline = redis.getExpire(key, TimeUnit.MILLISECONDS);
        List<?> second = redis.execute(script, List.of(key), "2", "10000");
        List<?> rejected = redis.execute(script, List.of(key), "2", "10000");
        assertThat(second.subList(0, 2)).isEqualTo(List.of(1L, 0L));
        assertThat(rejected.subList(0, 2)).isEqualTo(List.of(0L, 0L));
        assertThat((long) second.get(2)).isBetween(1L, deadline);
        assertThat((long) rejected.get(2)).isBetween(1L, (long) second.get(2));
        assertThat(redis.opsForValue().get(key)).isEqualTo("2");
    }

    private long user(String label) {
        long id = accounts.register(new RegisterRequest("Fixture", suffix + "-" + label + "@example.test",
                UUID.randomUUID().toString())).id();
        for (String policy : List.of("create", "details", "delete", "list")) {
            keys.add(PREFIX + policy + ":user:" + id);
        }
        return id;
    }

    private String bearer(long id) {
        return "Bearer " + tokens.issue(id).accessToken();
    }
}
