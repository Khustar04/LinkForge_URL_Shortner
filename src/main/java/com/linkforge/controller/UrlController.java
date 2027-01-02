package com.linkforge.controller;

import com.linkforge.dto.CreateUrlRequest;
import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.dto.UrlPageResponse;
import com.linkforge.service.UrlService;
import com.linkforge.util.AliasPolicy;
import io.swagger.v3.oas.annotations.Operation;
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

    @Operation(operationId = "create", tags = "Links", summary = "Create a short link", description = """
            Creates a link owned by the authenticated account. Omit customAlias for a random seven-character
            Base62 code. Custom codes share the global case-sensitive namespace. Deleted and expired codes stay
            reserved. Omit expiresAt for a permanent link.
            """)
    @PostMapping(path = URLS_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CreateUrlResponse create(@AuthenticationPrincipal Jwt jwt, @RequestBody CreateUrlRequest request) {
        return urlService.create(Long.parseLong(jwt.getSubject()), request.originalUrl(), request.customAlias(),
                request.expiration());
    }

    @Operation(operationId = "list", tags = "Links", summary = "List your links", description = """
            Zero-based offset pagination. Active and expired links are sorted by creation time then ID, newest
            first. Deleted links are excluded. A page past the last result is
            empty.
            """)
    @GetMapping(path = URLS_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UrlPageResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(urlService.listOwned(Long.parseLong(jwt.getSubject()), page, size));
    }

    @Operation(operationId = "getLink", tags = "Links", summary = "Read one of your links", description = """
            Returns private metadata for an active or expired link. Foreign, deleted, legacy and unknown codes
            all return 404.
            """)
    @GetMapping(path = OWNED_URL_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CreateUrlResponse> get(@AuthenticationPrincipal Jwt jwt, @PathVariable String shortCode) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(urlService.getOwned(Long.parseLong(jwt.getSubject()), shortCode));
    }

    @Operation(operationId = "deleteLink", tags = "Links", summary = "Soft-delete your link", description = """
            The owner can delete active or expired links. Repeating deletion preserves the first deletion
            timestamp and returns 204. The code remains occupied. Public requests subsequently receive
            410.
            """)
    @DeleteMapping(path = OWNED_URL_PATH)
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String shortCode) {
        urlService.deleteOwned(Long.parseLong(jwt.getSubject()), shortCode);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
