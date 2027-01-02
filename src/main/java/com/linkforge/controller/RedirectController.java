package com.linkforge.controller;

import com.linkforge.service.UrlService;
import com.linkforge.util.AliasPolicy;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RedirectController {

    private final UrlService urlService;

    public RedirectController(UrlService urlService) {
        this.urlService = urlService;
    }

    @Operation(operationId = "redirect", tags = "Redirects", summary = "Follow a short link", description = """
            Public for owned and legacy codes. Browsers may follow the 302 automatically and encounter
            cross-origin restrictions. Disable redirect following in an HTTP client to inspect Location. Only
            successful GET resolutions qualify for optional, best-effort asynchronous click
            recording.
            """)
    @GetMapping("/" + AliasPolicy.PATH_VARIABLE)
    public ResponseEntity<Void> redirect(@PathVariable String shortCode, HttpServletRequest request) {
        var result = urlService.resolveRedirect(shortCode);
        request.setAttribute(UrlService.ResolvedRedirect.class.getName(), result);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(result.destination())
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
