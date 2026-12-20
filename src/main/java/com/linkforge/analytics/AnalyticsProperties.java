package com.linkforge.analytics;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analytics")
public record AnalyticsProperties(boolean enabled, int asyncCorePoolSize, int asyncMaxPoolSize,
                                  int asyncQueueCapacity, int maxRangeDays) {
    public AnalyticsProperties {
        if (asyncCorePoolSize < 1 || asyncMaxPoolSize < asyncCorePoolSize || asyncMaxPoolSize > 16
                || asyncQueueCapacity < 1 || asyncQueueCapacity > 10000
                || maxRangeDays < 1 || maxRangeDays > 366) {
            throw new IllegalArgumentException("Invalid analytics worker, queue or range bounds");
        }
    }
}
