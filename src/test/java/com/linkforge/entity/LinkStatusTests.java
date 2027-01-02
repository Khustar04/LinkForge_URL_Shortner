package com.linkforge.entity;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LinkStatusTests {

    @Test
    void derivesStatusAtTheExactBoundaryAndGivesDeletionPriority() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        assertThat(LinkStatus.at(null, null, now)).isEqualTo(LinkStatus.ACTIVE);
        assertThat(LinkStatus.at(now.plusNanos(1), null, now)).isEqualTo(LinkStatus.ACTIVE);
        assertThat(LinkStatus.at(now, null, now)).isEqualTo(LinkStatus.EXPIRED);
        assertThat(LinkStatus.at(now.minusNanos(1), null, now)).isEqualTo(LinkStatus.EXPIRED);
        assertThat(LinkStatus.at(now.minusSeconds(1), now, now)).isEqualTo(LinkStatus.DELETED);
    }
}
