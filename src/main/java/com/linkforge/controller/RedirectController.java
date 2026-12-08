package com.linkforge.controller;

import com.linkforge.service.UrlService;
import com.linkforge.util.AliasPolicy;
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

    @GetMapping("/" + AliasPolicy.PATH_VARIABLE)
    public ResponseEntity<Void> redirect(@PathVariable String shortCode) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(urlService.resolveOriginalUrl(shortCode))
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
