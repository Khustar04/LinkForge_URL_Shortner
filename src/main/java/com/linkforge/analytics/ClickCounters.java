package com.linkforge.analytics;

import java.util.concurrent.atomic.LongAdder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class ClickCounters {
    private static final Logger LOG = LoggerFactory.getLogger(ClickCounters.class);
    final LongAdder submitted = new LongAdder();
    final LongAdder persisted = new LongAdder();
    final LongAdder failed = new LongAdder();
    final LongAdder dropped = new LongAdder();

    void report() {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Click totals submitted={} persisted={} failed={} dropped={}",
                    submitted.sum(), persisted.sum(), failed.sum(), dropped.sum());
        }
    }

    void loss(LongAdder counter) {
        counter.increment();
        long n = counter.sum();
        if (n == 1 || n % 100 == 0) {
            LOG.warn("Click recording losses failed={} dropped={}", failed.sum(), dropped.sum());
        }
        report();
    }
}
