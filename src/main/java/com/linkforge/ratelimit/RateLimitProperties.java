package com.linkforge.ratelimit;

import java.util.stream.IntStream;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(boolean enabled, int windowSeconds, int register, int login,
                                  int create, int list, int details, int delete, int redirect, int analytics) {
    public RateLimitProperties {
        if (windowSeconds < 1 || windowSeconds > 86400) {
            throw new IllegalArgumentException("Rate limit window must be 1 to 86400 seconds");
        }
        if (IntStream.of(register, login, create, list, details, delete, redirect, analytics)
                .anyMatch(value -> value < 1 || value > 1_000_000)) {
            throw new IllegalArgumentException("Rate limit quotas must be 1 to 1000000");
        }
    }
}
