package com.linkforge.ratelimit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.*;

class RateLimitTests {
    @ParameterizedTest
    @ValueSource(ints = {0, -1, 86401})
    void rejectsInvalidWindows(int seconds) {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RateLimitProperties(true, seconds, 1, 2, 3, 4, 5, 6, 7, 30));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 1000001})
    void rejectsInvalidLimits(int quota) {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RateLimitProperties(false, 60, 1, 2, 3, quota, 5, 6, 7, 30));
    }

    @Test
    void roundsUpEvenAtTheLastMillisecond() {
        assertThat(new RedisRateLimiter.Decision(false, 0, 0).retrySeconds()).isOne();
        assertThat(new RedisRateLimiter.Decision(false, 0, 1000).retrySeconds()).isOne();
        assertThat(new RedisRateLimiter.Decision(false, 0, 1001).retrySeconds()).isEqualTo(2);
    }

    @Test
    void normalizesLiteralPeersWithoutTrustingForwarders() {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "192.0.2.1");
        request.setRemoteAddr("::1");
        String loopback = RateLimitInterceptor.identity(request, RateLimitPolicy.LOGIN);
        request.setRemoteAddr("0:0:0:0:0:0:0:1");
        assertThat(RateLimitInterceptor.identity(request, RateLimitPolicy.LOGIN)).isEqualTo(loopback);
        request.setRemoteAddr("::ffff:127.0.0.1");
        assertThat(RateLimitInterceptor.identity(request, RateLimitPolicy.LOGIN)).isEqualTo("7f000001");
        request.setRemoteAddr("example.test");
        assertThat(RateLimitInterceptor.identity(request, RateLimitPolicy.LOGIN)).isNull();
    }
}
