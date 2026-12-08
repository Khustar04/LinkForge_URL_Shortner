package com.linkforge.controller;

import com.linkforge.dto.CreateUrlRequest;
import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.dto.UrlPageResponse;
import com.linkforge.service.UrlService;
import com.linkforge.util.AliasPolicy;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UrlController {

    public static final String URLS_PATH = "/api/v1/urls";
    public static final String OWNED_URL_PATH = URLS_PATH + "/" + AliasPolicy.PATH_VARIABLE;

    private final UrlService urlService;

    public UrlController(UrlService urlService) {
        this.urlService = urlService;
    }

    @PostMapping(path = URLS_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateUrlResponse create(@AuthenticationPrincipal Jwt jwt, @RequestBody CreateUrlRequest request) {
        return urlService.create(Long.parseLong(jwt.getSubject()), request.originalUrl(), request.customAlias(),
                request.expiration());
    }

    @GetMapping(path = URLS_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UrlPageResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(urlService.listOwned(Long.parseLong(jwt.getSubject()), page, size));
    }

    @GetMapping(path = OWNED_URL_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CreateUrlResponse> get(@AuthenticationPrincipal Jwt jwt, @PathVariable String shortCode) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(urlService.getOwned(Long.parseLong(jwt.getSubject()), shortCode));
    }

    @DeleteMapping(path = OWNED_URL_PATH)
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String shortCode) {
        urlService.deleteOwned(Long.parseLong(jwt.getSubject()), shortCode);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
