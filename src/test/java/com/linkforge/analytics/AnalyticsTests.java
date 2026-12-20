package com.linkforge.analytics;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.linkforge.exception.InvalidAnalyticsRange;
import com.linkforge.service.UrlService.ResolvedRedirect;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalyticsTests {
    private static final Instant TIME = Instant.parse("2028-02-29T23:59:59Z");
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final AsyncClickEventWriter writer = mock(AsyncClickEventWriter.class);
    private final ClickCounters counters = new ClickCounters();
    private final ClickRecorder recorder = new ClickRecorder(writer, counters);

    AnalyticsTests() {
        request.setMethod("GET");
        request.setAttribute(ResolvedRedirect.class.getName(), new ResolvedRedirect(4L, URI.create("https://example.test"), TIME));
        response.setStatus(302);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://127.0.0.1/", "https://[::1]/", "https://user:pass@example.test/",
            "file:///data", "bad input", "//relative", "http://localhost", "https://[invalid"})
    void dropsUntrustedSources(String input) {
        assertThat(RequestMetadataParser.parse(1, TIME, input, null).referrerDomain()).isEqualTo("Unknown");
    }

    @Test
    void boundsHeadersAndClassifiesFamilies() {
        String huge = "x".repeat(2049);
        assertThat(RequestMetadataParser.parse(1, TIME, "https://example.test/" + huge, huge))
                .isEqualTo(new ClickEventData(1, TIME, "Unknown", "Unknown", "Unknown", "Unknown"));
        assertThat(RequestMetadataParser.parse(1, TIME, "https://Example.TEST.:80/p?q=1", "iPad Safari/11"))
                .isEqualTo(new ClickEventData(1, TIME, "example.test", "Safari", "iOS", "Tablet"));
        assertThat(RequestMetadataParser.parse(1, TIME, null, "Windows Chrome/1 Edg/1"))
                .isEqualTo(new ClickEventData(1, TIME, "Unknown", "Edge", "Windows", "Desktop"));
    }

    @Test
    void consumesResolutionOnceWithOriginalClockValue() {
        recorder.afterCompletion(request, response, null, null);
        recorder.afterCompletion(request, response, null, null);
        verify(writer).write(new ClickEventData(4, TIME, "Unknown", "Unknown", "Unknown", "Unknown"));
        assertThat(counters.submitted.sum()).isOne();
    }

    @Test
    void excludesNonGetsFailuresAndRedispatch() {
        for (String method : new String[]{"HEAD", "OPTIONS", "POST"}) {
            request.setMethod(method);
            recorder.afterCompletion(request, response, null, null);
        }
        request.setMethod("GET");
        request.setDispatcherType(DispatcherType.ERROR);
        recorder.afterCompletion(request, response, null, null);
        request.setDispatcherType(DispatcherType.REQUEST);
        recorder.afterCompletion(request, response, null, new Exception());
        for (int status : new int[]{200, 404, 410, 429, 503}) {
            response.setStatus(status);
            recorder.afterCompletion(request, response, null, null);
        }
        verifyNoInteractions(writer);
    }

    @Test
    void rejectionIsVisibleWithoutChangingResponse() {
        doThrow(new TaskRejectedException("full")).when(writer).write(any());
        recorder.afterCompletion(request, response, null, null);
        assertThat(counters.dropped.sum()).isOne();
        assertThat(response.getStatus()).isEqualTo(302);
    }

    @Test
    void saturatedPoolRejectsAndDrainsAcceptedQueueOnShutdown() throws Exception {
        var pool = new AnalyticsConfiguration.Recording().clickExecutor(new AnalyticsProperties(true, 1, 1, 1, 90));
        pool.initialize();
        var gate = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        try {
            pool.execute(() -> {
                try {
                    gate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            pool.execute(done::countDown);
            assertThatThrownBy(() -> pool.execute(() -> fail("caller must never run this")))
                    .isInstanceOf(TaskRejectedException.class);
        } finally {
            gate.countDown();
            pool.destroy();
        }
        assertThat(done.getCount()).isZero();
    }

    @Test
    void enforcesConfigurationBounds() {
        assertThatIllegalArgumentException().isThrownBy(() -> new AnalyticsProperties(true, 2, 1, 1, 90));
        assertThatIllegalArgumentException().isThrownBy(() -> new AnalyticsProperties(true, 1, 1, 0, 90));
        assertThatIllegalArgumentException().isThrownBy(() -> new AnalyticsProperties(true, 1, 1, 1, 367));
    }

    @Test
    void calendarBoundsIncludeLeapDay() {
        LocalDate today = LocalDate.parse("2028-03-01");
        assertThat(ClickAnalyticsService.Range.parse(null, null, today, 90).from()).isEqualTo(today.minusDays(6));
        assertThat(ClickAnalyticsService.Range.parse(null, "2028-02-29", today, 1).from()).isEqualTo(today.minusDays(1));
        assertThatThrownBy(() -> ClickAnalyticsService.Range.parse("2028-02-30", null, today, 90))
                .isInstanceOf(InvalidAnalyticsRange.class);
    }
}
