package com.linkforge.analytics;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ClickWorkerIT {
    @Test
    void proxyReturnsWhileWorkerIsBlockedAndReportsTransactionFailure() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var worker = new AtomicReference<Thread>();
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> {
            worker.set(Thread.currentThread());
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            throw new TransactionSystemException("fixture");
        });
        var counters = new ClickCounters();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                    "fixture", java.util.Map.of("app.analytics.enabled", "true")));
            context.registerBean(AnalyticsProperties.class, () -> new AnalyticsProperties(true, 1, 1, 1, 90));
            context.registerBean(PlatformTransactionManager.class, () -> manager);
            context.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            context.registerBean(ClickCounters.class, () -> counters);
            context.register(AnalyticsConfiguration.Recording.class, AsyncClickEventWriter.class);
            context.refresh();
            try {
                context.getBean(AsyncClickEventWriter.class).write(RequestMetadataParser.parse(1, Instant.EPOCH, null, null));
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                assertThat(worker.get()).isNotSameAs(Thread.currentThread());
                assertThat(counters.failed.sum()).isZero();
            } finally {
                release.countDown();
            }
        }
        assertThat(counters.failed.sum()).isOne();
        assertThat(counters.persisted.sum()).isZero();
    }
}
