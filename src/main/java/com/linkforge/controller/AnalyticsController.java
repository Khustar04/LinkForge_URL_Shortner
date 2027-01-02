package com.linkforge.controller;

import com.linkforge.analytics.ClickAnalyticsService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AnalyticsController {
    public static final String ROOT = UrlController.OWNED_URL_PATH + "/analytics";
    public static final String GROUP = ROOT + "/{group:daily|referrers|devices|browsers|os}";
    private final ClickAnalyticsService analytics;

    public AnalyticsController(ClickAnalyticsService analytics) {
        this.analytics = analytics;
    }

    @GetMapping({ROOT, GROUP})
    public ResponseEntity<Object> report(@AuthenticationPrincipal Jwt jwt, @PathVariable String shortCode,
            @PathVariable(required = false) String group, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analytics.report(Long.parseLong(jwt.getSubject()), shortCode, group, from, to));
    }
}
