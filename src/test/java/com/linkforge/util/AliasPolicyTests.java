package com.linkforge.util;

import com.linkforge.exception.AliasException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AliasPolicyTests {

    @ParameterizedTest
    @ValueSource(strings = {"Ab1", "aBcDeF1234-_abcD", "My-Resume", "my_link"})
    void acceptsExactSupportedAliases(String alias) {
        assertThat(AliasPolicy.matchesFormat(alias)).isTrue();
        AliasPolicy.validateRequested(alias);
    }

    @ParameterizedTest(name = "invalid alias case {index}")
    @ValueSource(strings = {"", "   ", " front", "back ", "ab", "abcdefghijklmnopq", "ab/c", "ab.c",
            "ab?c", "ab#c", "ab\nc", "ab\tc", "café", "ab+c", "ab%c"})
    void rejectsUnsupportedAliases(String alias) {
        assertThatThrownBy(() -> AliasPolicy.validateRequested(alias))
                .isInstanceOfSatisfying(AliasException.class,
                        error -> assertThat(error.getReason()).isEqualTo(AliasException.Reason.INVALID_ALIAS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "AuTh", "ADMIN", "login", "register", "logout", "health", "actuator",
            "Swagger", "SWAGGER-UI", "error", "assets", "static", "favicon", "webjars"})
    void reservesInfrastructureNamesForAllocationButKeepsLookupFormat(String alias) {
        assertThat(AliasPolicy.matchesFormat(alias)).isTrue();
        assertThatThrownBy(() -> AliasPolicy.validateRequested(alias))
                .isInstanceOfSatisfying(AliasException.class,
                        error -> assertThat(error.getReason()).isEqualTo(AliasException.Reason.RESERVED_ALIAS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v3", "V3"})
    void recognizesShortReservedNames(String alias) {
        assertThatThrownBy(() -> AliasPolicy.validateRequested(alias))
                .isInstanceOfSatisfying(AliasException.class,
                        error -> assertThat(error.getReason()).isEqualTo(AliasException.Reason.RESERVED_ALIAS));
    }
}
