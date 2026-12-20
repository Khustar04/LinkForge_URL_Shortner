package com.linkforge.security;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

import org.springframework.security.oauth2.jwt.Jwt;

public record JwtPolicy(String issuer, String audience, Duration lifetime) {

    static final String TOKEN_TYPE = "at+jwt";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);
    private static final Pattern SUBJECT = Pattern.compile("[1-9][0-9]{0,18}");

    public JwtPolicy {
        if (issuer.isBlank() || audience.isBlank()) {
            throw new IllegalArgumentException("Set a nonblank JWT_ISSUER and JWT_AUDIENCE.");
        }
        if (lifetime.compareTo(Duration.ofMinutes(1)) < 0 || lifetime.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("JWT_ACCESS_TOKEN_TTL_SECONDS must be between 60 and 3600.");
        }
    }

    boolean accepts(Jwt jwt, Instant now) {
        var issued = jwt.getIssuedAt();
        var expiration = jwt.getExpiresAt();
        var validAfter = jwt.getNotBefore();
        var earliest = now.minus(CLOCK_SKEW);
        var latest = now.plus(CLOCK_SKEW);
        var audiences = jwt.getAudience();
        return TOKEN_TYPE.equals(jwt.getHeaders().get("typ"))
                && issuer.equals(jwt.getClaimAsString("iss"))
                && audiences != null && audiences.contains(audience)
                && validSubject(jwt.getSubject())
                && issued != null && expiration != null
                && !issued.isAfter(latest)
                && expiration.isAfter(earliest)
                && expiration.isAfter(issued)
                && Duration.between(issued, expiration).compareTo(lifetime) <= 0
                && (validAfter == null || (!validAfter.isAfter(latest) && validAfter.isBefore(expiration)));
    }

    private static boolean validSubject(String subject) {
        if (subject == null || !SUBJECT.matcher(subject).matches()) {
            return false;
        }
        try {
            Long.parseLong(subject);
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }
}
