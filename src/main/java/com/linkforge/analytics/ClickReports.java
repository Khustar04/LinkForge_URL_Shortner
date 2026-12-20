package com.linkforge.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;

import com.linkforge.analytics.ClickAnalyticsService.Range;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import static com.linkforge.analytics.ClickAnalyticsService.Range.midnight;

@Repository
class ClickReports {
    private final JdbcTemplate jdbc;

    ClickReports(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Summary(String shortCode, long totalClicks, long todayClicks, long last7DaysClicks,
                   long last30DaysClicks, Instant lastClickedAt) {}
    record Day(LocalDate date, long clicks) {}
    record Bucket(String label, long clicks) {}
    record Breakdown(long totalClicks, List<Bucket> items, long otherClicks) {}

    Summary summary(long id, String code, LocalDate today) {
        return jdbc.queryForObject("""
                SELECT count(*), count(*) FILTER (WHERE clicked_at >= ? AND clicked_at < ?),
                       count(*) FILTER (WHERE clicked_at >= ? AND clicked_at < ?),
                       count(*) FILTER (WHERE clicked_at >= ? AND clicked_at < ?), max(clicked_at)
                FROM click_events WHERE url_id = ?
                """, (rs, row) -> {
            var last = rs.getTimestamp(5);
            return new Summary(code, rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                    last == null ? null : last.toInstant());
        }, midnight(today), midnight(today.plusDays(1)), midnight(today.minusDays(6)), midnight(today.plusDays(1)),
                midnight(today.minusDays(29)), midnight(today.plusDays(1)), id);
    }

    List<Day> daily(long id, Range range) {
        var counts = new HashMap<LocalDate, Long>();
        jdbc.query("""
                SELECT (clicked_at AT TIME ZONE 'UTC')::date, count(*) FROM click_events
                WHERE url_id = ? AND clicked_at >= ? AND clicked_at < ? GROUP BY 1
                """, (RowCallbackHandler) rs -> counts.put(rs.getObject(1, LocalDate.class), rs.getLong(2)),
                id, midnight(range.from()), midnight(range.to().plusDays(1)));
        return range.from().datesUntil(range.to().plusDays(1))
                .map(date -> new Day(date, counts.getOrDefault(date, 0L))).toList();
    }

    Breakdown breakdown(long id, Range range, String group) {
        String column = switch (group) {
            case "referrers" -> "referrer_domain";
            case "devices" -> "device_type";
            case "browsers" -> "browser";
            case "os" -> "operating_system";
            default -> throw new IllegalArgumentException("Unknown dimension");
        };
        record Row(Bucket bucket, long total) {}
        var rows = jdbc.query("""
                SELECT %s COLLATE "C" AS label, count(*) AS clicks, sum(count(*)) OVER ()
                FROM click_events WHERE url_id = ? AND clicked_at >= ? AND clicked_at < ?
                GROUP BY 1 ORDER BY clicks DESC, label ASC LIMIT 50
                """.formatted(column), (rs, row) -> new Row(new Bucket(rs.getString(1), rs.getLong(2)), rs.getLong(3)),
                id, midnight(range.from()), midnight(range.to().plusDays(1)));
        long total = rows.isEmpty() ? 0 : rows.getFirst().total();
        var items = rows.stream().map(Row::bucket).toList();
        return new Breakdown(total, items, total - items.stream().mapToLong(Bucket::clicks).sum());
    }
}
