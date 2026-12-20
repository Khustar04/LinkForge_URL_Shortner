package com.linkforge.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
class JwtConfiguration {

    @Bean
    Clock jwtClock() {
        return Clock.systemUTC();
    }

    @Bean
    JwtPolicy jwtPolicy(@Value("${jwt.issuer}") String issuer, @Value("${jwt.audience}") String audience,
            @Value("${jwt.access-token-ttl-seconds}") String ttl) {
        try {
            return new JwtPolicy(issuer, audience, Duration.ofSeconds(Long.parseLong(ttl)));
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("JWT_ACCESS_TOKEN_TTL_SECONDS must be an integer between 60 and 3600.");
        }
    }

    @Bean
    SecretKey jwtSigningKey(@Value("${jwt.secret-base64}") String base64) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException ignored) {
            throw new IllegalArgumentException("JWT_SECRET_BASE64 must be valid Base64 encoding at least 32 bytes.");
        }
        try {
            if (decoded.length < 32) {
                throw new IllegalArgumentException("JWT_SECRET_BASE64 must encode at least 32 bytes.");
            }
            return new SecretKeySpec(decoded, "HmacSHA256");
        } finally {
            Arrays.fill(decoded, (byte) 0);
        }
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return NimbusJwtEncoder.withSecretKey(jwtSigningKey).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey, JwtPolicy policy, Clock jwtClock) {
        var decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .validateType(false)
                .build();
        decoder.setJwtValidator(jwt -> policy.accepts(jwt, jwtClock.instant())
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token")));
        return decoder;
    }
}
