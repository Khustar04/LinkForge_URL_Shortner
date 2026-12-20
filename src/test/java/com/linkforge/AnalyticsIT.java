package com.linkforge;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.repository.UrlRepository;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.analytics.enabled=true", "app.redirect-cache.enabled=true",
        "app.rate-limit.enabled=true", "app.rate-limit.analytics=10", "app.rate-limit.redirect=6",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.database=0",
        "spring.data.redis.connect-timeout=1s", "spring.data.redis.timeout=1s"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AnalyticsIT {
    private final String code = "Aa" + UUID.randomUUID().toString().substring(0, 8);
    private final String destination = "https://example.test/" + code;
    private final String root = "/api/v1/urls/" + code + "/analytics";
    private final String peer = "2001:db8::" + code.substring(2, 6) + ":" + code.substring(6);
    private long owner;
    private long other;
    private long id;
    @Autowired MockMvc mvc;
    @Autowired AuthService auth;
    @Autowired AccessTokenService tokens;
    @Autowired UrlService urls;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean UrlRepository repository;
    @MockitoSpyBean Clock clock;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        RedisRedirectIT.services(registry);
    }

    @BeforeEach
    void create() {
        owner = account("owner");
        other = account("other");
        urls.create(owner, destination, code);
        id = repository.visibleId(code, owner).orElseThrow();
    }

    private long account(String name) {
        return auth.register(new RegisterRequest("Analytics Fixture", code + name + "@example.test",
                UUID.randomUUID().toString())).id();
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM click_events WHERE url_id = ?", id);
        jdbc.update("DELETE FROM urls WHERE original_url = ?", destination);
        jdbc.update("DELETE FROM users WHERE id IN (?, ?)", owner, other);
        redis.delete("linkforge:redirect:v2:" + code);
        redis.delete("linkforge:ratelimit:v1:analytics:user:" + owner);
        redis.delete("linkforge:ratelimit:v1:analytics:user:" + other);
        redis.delete("linkforge:ratelimit:v1:redirect:ip:20010db80000000000000000" + code.substring(2));
    }

    private ResultActions report(long user, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + tokens.issue(user).accessToken()));
    }

    private int redirect(String alias) throws Exception {
        return mvc.perform(get("/" + alias).with(r -> { r.setRemoteAddr(peer); return r; })
                .header("Referer", "https://Source.TEST/private?secret=private")
                .header("User-Agent", "Android Mobile Chrome/1 sensitive"))
                .andReturn().getResponse().getStatus();
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM click_events WHERE url_id=?", Integer.class, id);
    }

    @Test
    void concurrentHitsHaveOneLookupAndOneSanitizedEventPerSuccess() throws Exception {
        assertThat(redirect(code)).isEqualTo(302);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var tasks = IntStream.range(0, 5).mapToObj(i -> pool.submit(() -> redirect(code))).toList();
            for (var task : tasks) {
                assertThat(task.get(10, TimeUnit.SECONDS)).isEqualTo(302);
            }
        }
        assertThat(redirect(code)).isEqualTo(429);
        verify(repository, times(1)).findByShortCode(code);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (count() < 6 && System.nanoTime() < deadline) {
            TimeUnit.MILLISECONDS.sleep(25);
        }
        assertThat(count()).isEqualTo(6);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM click_events WHERE url_id=? AND referrer_domain='source.test'
                AND browser='Chrome' AND operating_system='Android' AND device_type='Mobile'
                """, Integer.class, id)).isEqualTo(6);
        for (String group : new String[]{"referrers", "devices", "browsers", "os"}) {
            report(owner, root + "/" + group).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].clicks").value(6)).andExpect(jsonPath("$.otherClicks").value(0));
        }
    }

    @Test
    void authorizationAndLifecycle() throws Exception {
        mvc.perform(get(root)).andExpect(status().isUnauthorized());
        mvc.perform(get(root).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        report(other, root + "?ownerId=" + owner).andExpect(status().isNotFound());
        report(owner, root.replace(code, code.toLowerCase(java.util.Locale.ROOT))).andExpect(status().isNotFound());
        report(owner, root).andExpect(status().isOk()).andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.lastClickedAt").value(org.hamcrest.Matchers.nullValue()));
        assertThat(redirect("Un" + code)).isEqualTo(404);
        jdbc.update("UPDATE urls SET expires_at=now() WHERE id=?", id);
        assertThat(redirect(code)).isEqualTo(410);
        report(owner, root).andExpect(status().isOk());
        urls.deleteOwned(owner, code);
        assertThat(redirect(code)).isEqualTo(410);
        report(owner, root).andExpect(status().isNotFound());
        assertThat(count()).isZero();
    }

    @Test
    void utcBoundariesGapsAndInvalidRanges() throws Exception {
        Instant now = Instant.parse("2028-03-01T12:00:00Z");
        doReturn(now).when(clock).instant();
        for (int days : new int[]{0, 6, 7, 29, 30}) {
            jdbc.update("""
                    INSERT INTO click_events(url_id, clicked_at, referrer_domain, browser, operating_system, device_type)
                    VALUES (?, ?, 'site.test', 'Unknown', 'Unknown', 'Unknown')
                    """, id, Timestamp.from(now.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(days)
                    .atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        report(owner, root).andExpect(status().isOk()).andExpect(jsonPath("$.totalClicks").value(5))
                .andExpect(jsonPath("$.todayClicks").value(1)).andExpect(jsonPath("$.last7DaysClicks").value(2))
                .andExpect(jsonPath("$.last30DaysClicks").value(4));
        report(owner, root + "/daily").andExpect(jsonPath("$.length()").value(7))
                .andExpect(jsonPath("$[0].clicks").value(1)).andExpect(jsonPath("$[1].clicks").value(0))
                .andExpect(jsonPath("$[6].clicks").value(1));
        for (String query : new String[]{"from=bad", "from=2027-01-01", "to=2028-03-02",
                "from=2028-03-01&to=2028-02-29"}) {
            report(owner, root + "/daily?" + query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));
        }
    }

    @Test
    void capsReferrersAndRetainsHistoryAcrossLifecycleChanges() throws Exception {
        jdbc.update("""
                INSERT INTO click_events(url_id, clicked_at, referrer_domain, browser, operating_system, device_type)
                SELECT ?, now(), 'site' || lpad(i::text, 2, '0') || '.test', 'Unknown', 'Unknown', 'Unknown'
                FROM generate_series(1, 52) i
                """, id);
        jdbc.update("UPDATE urls SET expires_at=now() WHERE id=?", id);
        report(owner, root + "/referrers").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks").value(52)).andExpect(jsonPath("$.otherClicks").value(2))
                .andExpect(jsonPath("$.items.length()").value(50))
                .andExpect(jsonPath("$.items[0].label").value("site01.test"));
        urls.deleteOwned(owner, code);
        report(owner, root).andExpect(status().isNotFound());
        assertThat(count()).isEqualTo(52);
    }

    @Test
    void migrationPreservesV4InRollbackOnlySchema(
            @Autowired org.springframework.transaction.PlatformTransactionManager transactions) {
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            upgrade();
        });
    }

    private void upgrade() {
        String schema = "upgrade_" + code;
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET LOCAL search_path TO " + schema);
        for (String file : new String[]{"V1__create_urls_table", "V2__create_users_table",
                "V3__add_url_ownership", "V4__add_url_lifecycle"}) {
            apply(file);
        }
        jdbc.update("INSERT INTO urls (original_url, short_code, created_at) VALUES (?, ?, now())", destination, code);
        apply("V5__create_click_events_table");
        assertThat(jdbc.queryForObject("SELECT original_url FROM urls WHERE short_code=?", String.class, code))
                .isEqualTo(destination);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM click_events", Long.class)).isZero();
    }

    private void apply(String file) {
        var resource = new org.springframework.core.io.ClassPathResource("db/migration/" + file + ".sql");
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection, resource);
            return null;
        });
    }

    @Test
    void unsafeLimiterStateFailsOpenOnlyForAuthorizedReads() throws Exception {
        for (long user : new long[]{owner, other}) {
            redis.opsForValue().set("linkforge:ratelimit:v1:analytics:user:" + user, "invalid",
                    java.time.Duration.ofMinutes(1));
        }
        report(owner, root).andExpect(status().isOk());
        report(other, root).andExpect(status().isNotFound());
        mvc.perform(get(root)).andExpect(status().isUnauthorized());
    }

    @Test
    void sharesQuotaAcrossReportsAndAliasesButNotOwners() throws Exception {
        for (int i = 0; i < 10; i++) {
            report(owner, root + "/daily").andExpect(status().isOk());
        }
        report(owner, root.replace(code, "X" + code) + "/devices?userId=" + other)
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        report(other, root).andExpect(status().isNotFound());
        report(owner, "/api/v1/urls/" + code).andExpect(status().isOk());
    }
}
