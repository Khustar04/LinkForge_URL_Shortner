package com.linkforge.ratelimit;

import java.util.Locale;
import java.util.function.ToIntFunction;

import com.linkforge.controller.AnalyticsController;
import com.linkforge.controller.AuthController;
import com.linkforge.controller.LoginController;
import com.linkforge.controller.RedirectController;
import com.linkforge.controller.UrlController;
import org.springframework.web.method.HandlerMethod;

enum RateLimitPolicy {
    ANALYTICS(AnalyticsController.class, "report", "GET", false, RateLimitProperties::analytics),
    REGISTER(AuthController.class, "register", "POST", true, RateLimitProperties::register),
    LOGIN(LoginController.class, "login", "POST", true, RateLimitProperties::login),
    CREATE(UrlController.class, "create", "POST", true, RateLimitProperties::create),
    LIST(UrlController.class, "list", "GET", false, RateLimitProperties::list),
    DETAILS(UrlController.class, "get", "GET", false, RateLimitProperties::details),
    DELETE(UrlController.class, "delete", "DELETE", false, RateLimitProperties::delete),
    REDIRECT(RedirectController.class, "redirect", "GET", false, RateLimitProperties::redirect);

    private final Class<?> controller;
    private final String operation;
    private final String verb;
    final boolean failClosed;
    final ToIntFunction<RateLimitProperties> quota;

    RateLimitPolicy(Class<?> controller, String operation, String verb, boolean failClosed,
                    ToIntFunction<RateLimitProperties> quota) {
        this.controller = controller;
        this.operation = operation;
        this.verb = verb;
        this.failClosed = failClosed;
        this.quota = quota;
    }

    static RateLimitPolicy select(Object handler, String verb) {
        if (handler instanceof HandlerMethod method) {
            for (var policy : values()) {
                if (policy.controller == method.getBeanType() && policy.verb.equals(verb)
                        && policy.operation.equals(method.getMethod().getName())) {
                    return policy;
                }
            }
        }
        return null;
    }

    boolean perUser() {
        return this == ANALYTICS || controller == UrlController.class;
    }

    String key(String identity) {
        return "linkforge:ratelimit:v1:" + name().toLowerCase(Locale.ROOT)
                + (perUser() ? ":user:" : ":ip:") + identity;
    }
}
