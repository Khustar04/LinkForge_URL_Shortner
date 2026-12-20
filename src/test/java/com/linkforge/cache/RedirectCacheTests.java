package com.linkforge.cache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RedirectCacheTests {

    private static final String CODE = "Cache-Alias";
    private static final List<String> KEYS = List.of("linkforge:redirect:v2:" + CODE);
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @Test
    void disabledCacheDoesNotCallRedis() {
        var cache = cache(false);
        assertThat(cache.lookup(CODE)).isNull();
        cache.store(CODE, entry(null));
        cache.invalidate(CODE);
        verifyNoInteractions(redis);
    }

    @Test
    void writeFailureDisablesCacheForLifeOfProcess() {
        var cache = cache(true);
        when(redis.execute(any(RedisScript.class), eq(KEYS), anyString(), eq(Long.toString(NOW.plusSeconds(300).toEpochMilli()))))
                .thenThrow(new QueryTimeoutException("fixture"));
        cache.store(CODE, entry(null));
        assertThat(cache.usable()).isFalse();
        assertThat(cache.lookup(CODE)).isNull();
        cache.invalidate(CODE);
        verify(redis, never()).delete(anyString());
    }

    @Test
    void readTimeoutImmediatelyFallsBackAndFutureReadsBypass() {
        var cache = cache(true);
        when(redis.execute(any(RedisScript.class), eq(KEYS))).thenThrow(new QueryTimeoutException("fixture"));
        assertThat(cache.lookup(CODE)).isNull();
        assertThat(cache.lookup(CODE)).isNull();
        verify(redis).execute(any(RedisScript.class), eq(KEYS));
    }

    @Test
    void invalidationTimeoutRetiresTheGeneration() {
        var cache = cache(true);
        when(redis.delete(KEYS.getFirst())).thenThrow(new QueryTimeoutException("fixture"));
        cache.invalidate(CODE);
        assertThat(cache.usable()).isFalse();
        assertThat(cache.lookup(CODE)).isNull();
        cache.invalidate(CODE);
        verify(redis).delete(KEYS.getFirst());
    }

    @Test
    void roundsEffectiveDeadlineDownAndSkipsZeroAndNegativeTtl() {
        var cache = cache(true);
        cache.store(CODE, entry(NOW));
        cache.store(CODE, entry(NOW.minusSeconds(1)));
        cache.store(CODE, entry(NOW.plusNanos(999_999)));
        verifyNoInteractions(redis);
        String deadline = Long.toString(NOW.plusMillis(8).toEpochMilli());
        when(redis.execute(any(RedisScript.class), eq(KEYS), anyString(), eq(deadline))).thenReturn("OK");
        cache.store(CODE, entry(NOW.plusNanos(8_999_999)));
        verify(redis).execute(any(RedisScript.class), eq(KEYS), anyString(), eq(deadline));
    }

    @Test
    void aPositiveRedisTtlCannotExtendLinkLifetime() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(1));
        var cache = new RedirectCache(redis, clock, true, 300, "localhost", 6379, 0,
                Duration.ofMillis(200), Duration.ofMillis(200));
        doAnswer(write -> {
            String payload = write.getArgument(2);
            when(redis.execute(any(RedisScript.class), eq(KEYS))).thenReturn(payload);
            return "OK";
        }).when(redis).execute(any(RedisScript.class), eq(KEYS), anyString(), anyString());
        cache.store(CODE, entry(NOW.plusSeconds(1)));
        assertThat(cache.lookup(CODE)).isNull();
    }

    private RedirectCache cache(boolean enabled) {
        return new RedirectCache(redis, Clock.fixed(NOW, ZoneOffset.UTC), enabled, 300,
                "localhost", 6379, 0, Duration.ofMillis(200), Duration.ofMillis(200));
    }

    private static RedirectCache.Entry entry(Instant expiration) {
        return new RedirectCache.Entry(1L, "https://example.test/path", expiration);
    }
}

