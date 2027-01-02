package com.linkforge.config;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RedirectRedisConfiguration {

    @Bean
    LettuceClientOptionsBuilderCustomizer redirectCacheClientOptions() {
        // Never silently accept a reconnected server's snapshot within the same cache generation.
        return options -> options.autoReconnect(false).disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
    }
}

