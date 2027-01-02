package com.linkforge.analytics;

import java.sql.Timestamp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AsyncClickEventWriter {
    private final TransactionTemplate transaction;
    private final JdbcTemplate jdbc;
    private final ClickCounters counters;

    AsyncClickEventWriter(PlatformTransactionManager manager, JdbcTemplate jdbc, ClickCounters counters) {
        this.transaction = new TransactionTemplate(manager);
        this.jdbc = jdbc;
        this.counters = counters;
    }

    @Async("clickExecutor")
    public void write(ClickEventData event) {
        try {
            transaction.executeWithoutResult(status -> jdbc.update("""
                    INSERT INTO click_events (url_id, clicked_at, referrer_domain, browser, operating_system, device_type)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, event.urlId(), Timestamp.from(event.clickedAt()), event.referrerDomain(), event.browser(),
                    event.operatingSystem(), event.deviceType()));
            counters.persisted.increment();
            counters.report();
        } catch (RuntimeException persistenceFailure) {
            counters.loss(counters.failed);
        }
    }
}
