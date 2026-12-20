package com.linkforge.analytics;

import com.linkforge.service.UrlService.ResolvedRedirect;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

record ClickRecorder(AsyncClickEventWriter writer, ClickCounters counters) implements HandlerInterceptor {
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception error) {
        String key = ResolvedRedirect.class.getName();
        if (error != null || response.getStatus() != 302 || !"GET".equals(request.getMethod())
                || request.getDispatcherType() != DispatcherType.REQUEST
                || !(request.getAttribute(key) instanceof ResolvedRedirect redirect)) {
            return;
        }
        request.removeAttribute(key);
        try {
            writer.write(RequestMetadataParser.parse(redirect.urlId(), redirect.resolvedAt(),
                    request.getHeader("Referer"), request.getHeader("User-Agent")));
            counters.submitted.increment();
            counters.report();
        } catch (RuntimeException rejectedOrInvalid) {
            counters.loss(counters.dropped);
        }
    }
}
