package com.linkforge.cache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class RedirectCache {

    private static final Logger LOG = LoggerFactory.getLogger(RedirectCache.class);
    private static final String PREFIX = "linkforge:redirect:v2:";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final RedisScript<String> READ = RedisScript.of("""
            if redis.call('PTTL', KEYS[1]) > 0 then
                return redis.call('GET', KEYS[1])
            end
            return nil
            """, String.class);
    private static final RedisScript<String> WRITE = RedisScript.of("""
            return redis.call('SET', KEYS[1], ARGV[1], 'PXAT', ARGV[2]) and 'OK'
            """, String.class);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final Duration ttl;
    private final AtomicBoolean usable;
    private final String generation = UUID.randomUUID().toString();
    private final ReentrantLock[] stripes = new ReentrantLock[256];

    public RedirectCache(StringRedisTemplate redis, Clock clock,
            @Value("${app.redirect-cache.enabled}") boolean enabled,
            @Value("${app.redirect-cache.ttl-seconds}") int ttlSeconds,
            @Value("${spring.data.redis.host}") String host,
            @Value("${spring.data.redis.port}") int port,
            @Value("${spring.data.redis.database}") int database,
            @Value("${spring.data.redis.connect-timeout}") Duration connectTimeout,
            @Value("${spring.data.redis.timeout}") Duration commandTimeout) {
        if (host.isBlank() || port < 1 || port > 65535 || database < 0
                || !validTimeout(connectTimeout) || !validTimeout(commandTimeout)
                || ttlSeconds < 1 || ttlSeconds > 3600) {
            throw new IllegalArgumentException("Invalid redirect cache configuration");
        }
        this.redis = redis;
        this.clock = clock;
        this.ttl = Duration.ofSeconds(ttlSeconds);
        this.usable = new AtomicBoolean(enabled);
        Arrays.setAll(stripes, index -> new ReentrantLock());
    }

    private static boolean validTimeout(Duration timeout) {
        return timeout.compareTo(Duration.ofMillis(1)) >= 0
                && timeout.compareTo(Duration.ofSeconds(2)) <= 0;
    }

    public boolean usable() {
        return usable.get();
    }

    public ReentrantLock stripe(String code) {
        return stripes[Math.floorMod(code.hashCode(), stripes.length)];
    }

    public Entry lookup(String code) {
        if (!usable()) {
            return null;
        }
        String raw;
        try {
            raw = redis.execute(READ, List.of(key(code)));
        } catch (DataAccessException e) {
            bypass("read");
            return null;
        }
        if (raw == null) {
            LOG.debug("Redirect cache miss");
            return null;
        }
        try {
            var payload = raw.length() <= 16384 ? JSON.readTree(raw) : null;
            if (payload == null || !payload.isObject() || payload.size() != 4
                    || !payload.path("urlId").isIntegralNumber() || !payload.path("urlId").canConvertToLong()
                    || payload.path("urlId").asLong() <= 0
                    || !payload.path("generation").isString() || !payload.path("originalUrl").isString()
                    || !(payload.path("expiresAt").isNull() || payload.path("expiresAt").isString())) {
                LOG.debug("Redirect cache malformed entry");
                return null;
            }
            if (!generation.equals(payload.path("generation").asString())) {
                LOG.debug("Redirect cache miss from a different process generation");
                return null;
            }
            Instant expiresAt = payload.path("expiresAt").isNull() ? null
                    : Instant.parse(payload.path("expiresAt").asString());
            if (expiresAt != null && !expiresAt.isAfter(clock.instant())) {
                LOG.debug("Redirect cache miss at link expiration");
                return null;
            }
            return new Entry(payload.path("urlId").asLong(), payload.path("originalUrl").asString(), expiresAt);
        } catch (JacksonException | DateTimeParseException e) {
            LOG.debug("Redirect cache malformed entry");
            return null;
        }
    }

    public void store(String code, Entry entry) {
        if (!usable()) {
            return;
        }
        var payload = JSON.createObjectNode().put("urlId", entry.urlId()).put("generation", generation).put("originalUrl", entry.originalUrl());
        if (entry.expiresAt() == null) {
            payload.putNull("expiresAt");
        } else {
            payload.put("expiresAt", entry.expiresAt().toString());
        }
        Instant now = clock.instant();
        Instant deadline = now.plus(ttl);
        if (entry.expiresAt() != null && entry.expiresAt().isBefore(deadline)) {
            deadline = entry.expiresAt();
        }
        long millis = deadline.toEpochMilli();
        if (millis <= now.toEpochMilli()) {
            return;
        }
        try {
            if ("OK".equals(redis.execute(WRITE, List.of(key(code)), payload.toString(), Long.toString(millis)))) {
                LOG.debug("Redirect cache store");
            } else {
                bypass("write");
            }
        } catch (DataAccessException e) {
            bypass("write");
        }
    }

    public void invalidate(String code) {
        if (!usable()) {
            return;
        }
        try {
            if (redis.delete(key(code)) == null) {
                bypass("invalidation");
            } else {
                LOG.debug("Redirect cache invalidation");
            }
        } catch (DataAccessException e) {
            bypass("invalidation");
        }
    }

    private void bypass(String operation) {
        if (usable.getAndSet(false)) {
            LOG.warn("Redirect cache {} failed. Using PostgreSQL until application restart.", operation);
        }
    }

    private static String key(String code) {
        return PREFIX + code;
    }

    public record Entry(long urlId, String originalUrl, Instant expiresAt) {
        public boolean activeAt(Instant now) {
            return expiresAt == null || expiresAt.isAfter(now);
        }

        @Override
        public String toString() {
            return "Redirect cache entry";
        }
    }
}

