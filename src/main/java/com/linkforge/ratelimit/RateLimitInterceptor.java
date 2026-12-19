package com.linkforge.ratelimit;

import java.io.IOException;
import java.util.HexFormat;

import com.linkforge.exception.ApiProblems;
import io.netty.util.NetUtil;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.HandlerInterceptor;
import tools.jackson.databind.ObjectMapper;

record RateLimitInterceptor(RedisRateLimiter limiter, RateLimitProperties settings, ObjectMapper mapper)
        implements HandlerInterceptor {
    private static final Logger LOG = LoggerFactory.getLogger(RateLimitInterceptor.class);
    private static final String CHECKED = RateLimitInterceptor.class.getName() + ".checked";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (request.getDispatcherType() != DispatcherType.REQUEST || request.getAttribute(CHECKED) != null) {
            return true;
        }
        var policy = RateLimitPolicy.select(handler, request.getMethod());
        if (policy == null) {
            return true;
        }
        request.setAttribute(CHECKED, true);
        String identity = identity(request, policy);
        var decision = identity == null ? null : limiter.consume(policy.key(identity),
                policy.quota.applyAsInt(settings), settings.windowSeconds());
        if (decision == null) {
            LOG.debug("Limiter unavailable for {}. Fail-closed = {}", policy, policy.failClosed);
            if (!policy.failClosed) {
                return true;
            }
            return reject(request, response, 503, "RATE_LIMITER_UNAVAILABLE", "Please try again later.");
        }
        if (decision.allowed()) {
            LOG.debug("Rate limit allowed {}", policy);
            return true;
        }
        LOG.debug("Rate limit exhausted for {}", policy);
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(decision.retrySeconds()));
        return reject(request, response, 429, "RATE_LIMIT_EXCEEDED", "Too many requests. Please try again later.");
    }

    static String identity(HttpServletRequest request, RateLimitPolicy policy) {
        if (policy.perUser()) {
            return request.getUserPrincipal() instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()
                    ? jwt.getToken().getSubject() : null;
        }
        byte[] address = NetUtil.createByteArrayFromIpAddressString(request.getRemoteAddr());
        if (address == null) {
            return null;
        }
        if (address.length == 16 && NetUtil.isValidIpV6Address(request.getRemoteAddr())
                && HexFormat.of().formatHex(address, 0, 12).equals("00000000000000000000ffff")) {
            return HexFormat.of().formatHex(address, 12, 16);
        }
        return HexFormat.of().formatHex(address);
    }

    private boolean reject(HttpServletRequest request, HttpServletResponse response, int status,
                           String code, String detail) throws IOException {
        response.setStatus(status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiProblems.create(status, code, detail, request));
        return false;
    }
}
