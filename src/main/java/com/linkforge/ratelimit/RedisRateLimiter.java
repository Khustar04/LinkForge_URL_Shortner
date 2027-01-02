package com.linkforge.ratelimit;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

final class RedisRateLimiter implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(RedisRateLimiter.class);
    private static final RedisScript<List> SCRIPT = RedisScript.of(
            new ClassPathResource("redis/consume.lua"), List.class);
    private final LettuceConnectionFactory connections;
    private final StringRedisTemplate redis;
    private final AtomicLong retryAt = new AtomicLong();

    RedisRateLimiter(LettuceConnectionFactory existing) {
        // Share Boot's resources and timeout policy. Only the limiter can reset its connection.
        connections = new LettuceConnectionFactory(existing.getStandaloneConfiguration(),
                existing.getClientConfiguration());
        connections.afterPropertiesSet();
        redis = new StringRedisTemplate(connections);
    }

    record Decision(boolean allowed, long remaining, long millis) {
        long retrySeconds() {
            return Math.max(1, (millis + 999) / 1000);
        }
    }

    Decision consume(String key, int maximum, int seconds) {
        long deadline = retryAt.get();
        if (deadline != 0 && (System.nanoTime() - deadline < 0 || !retryAt.compareAndSet(deadline, 0))) {
            return null;
        }
        try {
            List<?> result = redis.execute(SCRIPT, List.of(key), Integer.toString(maximum),
                    Long.toString(seconds * 1000L));
            if (result != null && result.size() == 3 && result.get(0) instanceof Long flag
                    && (flag == 0 || flag == 1) && result.get(1) instanceof Long remaining
                    && remaining >= 0 && remaining < maximum && result.get(2) instanceof Long ttl && ttl >= 0) {
                return new Decision(flag == 1, remaining, ttl);
            }
            LOG.debug("Invalid rate limit counter or script result");
        } catch (DataAccessException failure) {
            if (retryAt.compareAndSet(0, System.nanoTime() + TimeUnit.SECONDS.toNanos(1))) {
                LOG.warn("Rate limiter Redis command failed. Cooling down for one second.");
                connections.resetConnection();
            }
        }
        return null;
    }

    @Override
    public void close() {
        connections.destroy();
    }
}
