package com.linkforge.util;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.linkforge.exception.AliasException;

public final class AliasPolicy {

    private static final String FORMAT_REGEX = "[A-Za-z0-9_-]{3,16}";
    public static final String PATH_VARIABLE = "{shortCode:" + FORMAT_REGEX + "}";
    private static final Pattern FORMAT = Pattern.compile(FORMAT_REGEX);
    private static final Set<String> RESERVED = Set.of(
            "api", "auth", "admin", "login", "register", "logout", "health", "actuator",
            "swagger", "swagger-ui", "v3", "webjars", "error",
            "assets", "static", "favicon");

    private AliasPolicy() {
    }

    public static boolean matchesFormat(String code) {
        return code != null && FORMAT.matcher(code).matches();
    }

    public static boolean isReserved(String code) {
        return code != null && RESERVED.contains(code.toLowerCase(Locale.ROOT));
    }

    public static void validateRequested(String alias) {
        if (isReserved(alias)) {
            throw new AliasException(AliasException.Reason.RESERVED_ALIAS);
        }
        if (!matchesFormat(alias)) {
            throw new AliasException(AliasException.Reason.INVALID_ALIAS);
        }
    }
}
