package com.linkforge.analytics;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AnalyticsProperties.class)
class AnalyticsConfiguration {
    @Configuration(proxyBeanMethods = false)
    @EnableAsync
    @ConditionalOnProperty(name = "app.analytics.enabled", havingValue = "true")
    static class Recording {
        @Bean(defaultCandidate = false)
        ThreadPoolTaskExecutor clickExecutor(AnalyticsProperties settings) {
            var executor = new ThreadPoolTaskExecutor();
            executor.setThreadNamePrefix("click-");
            executor.setCorePoolSize(settings.asyncCorePoolSize());
            executor.setMaxPoolSize(settings.asyncMaxPoolSize());
            executor.setQueueCapacity(settings.asyncQueueCapacity());
            executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
            executor.setDaemon(true);
            executor.setWaitForTasksToCompleteOnShutdown(true);
            executor.setAwaitTerminationSeconds(5);
            return executor;
        }

        @Bean
        WebMvcConfigurer clickMvc(AsyncClickEventWriter writer, ClickCounters counters) {
            return new WebMvcConfigurer() {
                @Override
                public void addInterceptors(InterceptorRegistry registry) {
                    registry.addInterceptor(new ClickRecorder(writer, counters));
                }
            };
        }
    }
}
