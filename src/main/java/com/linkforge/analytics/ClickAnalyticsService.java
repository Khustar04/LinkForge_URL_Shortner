package com.linkforge.analytics;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

import com.linkforge.exception.InvalidAnalyticsRange;
import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.repository.UrlRepository;
import com.linkforge.service.CurrentAccountService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClickAnalyticsService {
    private final CurrentAccountService accounts;
    private final UrlRepository urls;
    private final ClickReports reports;
    private final Clock clock;
    private final AnalyticsProperties settings;

    public ClickAnalyticsService(CurrentAccountService accounts, UrlRepository urls, ClickReports reports,
                                 Clock clock, AnalyticsProperties settings) {
        this.accounts = accounts;
        this.urls = urls;
        this.reports = reports;
        this.clock = clock;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Object report(long owner, String code, String group, String from, String to) {
        accounts.requireExisting(owner);
        long id = urls.visibleId(code, owner).orElseThrow(UrlNotFoundException::new);
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (group == null) {
            return reports.summary(id, code, today);
        }
        Range range = Range.parse(from, to, today, settings.maxRangeDays());
        return group.equals("daily") ? reports.daily(id, range) : reports.breakdown(id, range, group);
    }

    record Range(LocalDate from, LocalDate to) {
        static Range parse(String from, String to, LocalDate today, int limit) {
            LocalDate end = to == null ? today : date(to);
            LocalDate start = from == null ? end.minusDays(Math.min(7, limit) - 1L) : date(from);
            if (start.getYear() < 1 || end.isAfter(today) || start.isAfter(end)
                    || start.plusDays(limit).compareTo(end) <= 0) {
                throw new InvalidAnalyticsRange();
            }
            return new Range(start, end);
        }

        private static LocalDate date(String value) {
            try {
                if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                    throw new InvalidAnalyticsRange();
                }
                return LocalDate.parse(value);
            } catch (DateTimeParseException invalid) {
                throw new InvalidAnalyticsRange();
            }
        }

        static Timestamp midnight(LocalDate day) {
            return Timestamp.from(day.atStartOfDay(ZoneOffset.UTC).toInstant());
        }
    }
}
