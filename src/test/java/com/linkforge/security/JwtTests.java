package com.linkforge.security;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTests {

    private static final Instant NOW = Instant.parse("2026-12-06T07:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final JwtPolicy POLICY = new JwtPolicy("test-linkforge", "test-api", Duration.ofMinutes(15));

    private final JwtConfiguration config = new JwtConfiguration();
    private final SecretKey key = randomKey("HmacSHA256", 32);
    private final JwtEncoder encoder = config.jwtEncoder(key);

    @Test
    void issuedTokenIsVerifiableAndContainsOnlyExpectedClaims() {
        var response = new AccessTokenService(encoder, POLICY, CLOCK).issue(42);
        var jwt = config.jwtDecoder(key, POLICY, CLOCK).decode(response.accessToken());
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(900);
        assertThat(response.toString().contains(response.accessToken())).isFalse();
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256").containsEntry("typ", "at+jwt");
        assertThat(jwt.getClaims()).containsOnlyKeys("sub", "iss", "aud", "iat", "exp");
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(POLICY.issuer());
        assertThat(jwt.getAudience()).containsExactly(POLICY.audience());
        assertThat(jwt.getIssuedAt()).isEqualTo(NOW);
        assertThat(jwt.getExpiresAt()).isEqualTo(NOW.plusSeconds(900));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidClaims")
    void rejectsInvalidClaimsEvenWhenSignatureIsValid(String scenario, Consumer<JwtClaimsSet.Builder> change) {
        var claims = normalClaims();
        change.accept(claims);
        reject(sign(encoder, MacAlgorithm.HS256, "at+jwt", claims.build()));
    }

    private static Stream<Arguments> invalidClaims() {
        return Stream.of(
                invalid("wrong issuer", claims -> claims.issuer("other-issuer")),
                invalid("missing issuer", claims -> claims.claims(values -> values.remove("iss"))),
                invalid("wrong audience", claims -> claims.audience(List.of("other-api"))),
                invalid("missing audience", claims -> claims.claims(values -> values.remove("aud"))),
                invalid("missing expiration", claims -> claims.claims(values -> values.remove("exp"))),
                invalid("missing issuance", claims -> claims.claims(values -> values.remove("iat"))),
                invalid("missing subject", claims -> claims.claims(values -> values.remove("sub"))),
                invalid("noncanonical subject", claims -> claims.subject("01")),
                invalid("overflowing subject", claims -> claims.subject("9223372036854775808")),
                invalid("nonnumeric subject", claims -> claims.subject("person@example.test")),
                invalid("expired beyond skew", claims -> claims.issuedAt(NOW.minusSeconds(90))
                        .expiresAt(NOW.minusSeconds(30))),
                invalid("future issuance", claims -> claims.issuedAt(NOW.plusSeconds(31))),
                invalid("future not-before", claims -> claims.notBefore(NOW.plusSeconds(31))),
                invalid("not-before at expiration", claims -> claims.notBefore(NOW.plusSeconds(900))),
                invalid("longer than configured", claims -> claims.expiresAt(NOW.plusSeconds(901))));
    }

    @Test
    void rejectsSignedTokenThatExpiresBeforeIssuance() throws Exception {
        // The Spring encoder rejects this interval before returning a token.
        var claims = new JWTClaimsSet.Builder().subject("42").issuer(POLICY.issuer()).audience(POLICY.audience())
                .issueTime(Date.from(NOW)).expirationTime(Date.from(NOW.minusSeconds(1))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(new JOSEObjectType("at+jwt"))
                .build(), claims);
        token.sign(new MACSigner(key));
        reject(token.serialize());
    }

    @Test
    void acceptsTokenWithinExplicitSkew() {
        String token = sign(encoder, MacAlgorithm.HS256, "at+jwt",
                normalClaims().issuedAt(NOW.minusSeconds(89)).expiresAt(NOW.minusSeconds(29)).build());
        assertThat(config.jwtDecoder(key, POLICY, CLOCK).decode(token).getSubject()).isEqualTo("42");
    }

    @Test
    void rejectsChangedPayloadSignatureAndWrongKey() {
        String[] valid = sign(encoder, MacAlgorithm.HS256, "at+jwt", normalClaims().build()).split("\\.");
        String[] other = sign(encoder, MacAlgorithm.HS256, "at+jwt", normalClaims().subject("43").build()).split("\\.");
        reject(String.join(".", valid[0], other[1], valid[2]));
        String altered = (valid[2].startsWith("A") ? "B" : "A") + valid[2].substring(1);
        reject(String.join(".", valid[0], valid[1], altered));
        reject(sign(config.jwtEncoder(randomKey("HmacSHA256", 32)), MacAlgorithm.HS256, "at+jwt", normalClaims().build()));
    }

    @Test
    void rejectsUnsignedTokensUnsupportedAlgorithmsAndOtherTokenTypes() {
        reject(new PlainJWT(new JWTClaimsSet.Builder().subject("42").build()).serialize());
        SecretKey sharedBytes = randomKey("HmacSHA256", 64);
        SecretKey wideKey = new SecretKeySpec(sharedBytes.getEncoded(), "HmacSHA512");
        var hs512 = NimbusJwtEncoder.withSecretKey(wideKey).algorithm(MacAlgorithm.HS512).build();
        String alternateAlgorithm = sign(hs512, MacAlgorithm.HS512, "at+jwt", normalClaims().build());
        assertThatThrownBy(() -> config.jwtDecoder(sharedBytes, POLICY, CLOCK).decode(alternateAlgorithm))
                .isInstanceOf(JwtException.class);
        reject(sign(encoder, MacAlgorithm.HS256, "JWT", normalClaims().build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "not*base64", "YQ=="})
    void invalidKeyFailsContextStartup(String value) {
        new ApplicationContextRunner().withUserConfiguration(JwtConfiguration.class)
                .withPropertyValues("jwt.issuer=linkforge", "jwt.audience=linkforge-api",
                        "jwt.access-token-ttl-seconds=900", "jwt.secret-base64=" + value)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasStackTraceContaining("JWT_SECRET_BASE64"));
    }

    @Test
    void rejectsInvalidTtl() {
        assertThatThrownBy(() -> config.jwtPolicy("issuer", "audience", "59"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.jwtPolicy("issuer", "audience", "3601"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.jwtPolicy("issuer", "audience", "invalid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void reject(String token) {
        assertThatThrownBy(() -> config.jwtDecoder(key, POLICY, CLOCK).decode(token))
                .isInstanceOf(JwtException.class);
    }

    private static Arguments invalid(String description, Consumer<JwtClaimsSet.Builder> change) {
        return Arguments.of(description, change);
    }

    private static JwtClaimsSet.Builder normalClaims() {
        return JwtClaimsSet.builder().subject("42").issuer(POLICY.issuer()).audience(List.of(POLICY.audience()))
                .issuedAt(NOW).expiresAt(NOW.plus(POLICY.lifetime()));
    }

    private static String sign(JwtEncoder encoder, MacAlgorithm algorithm, String type, JwtClaimsSet claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(algorithm).type(type).build(), claims))
                .getTokenValue();
    }

    private static SecretKey randomKey(String algorithm, int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return new SecretKeySpec(bytes, algorithm);
    }
}
