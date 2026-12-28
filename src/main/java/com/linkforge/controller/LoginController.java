package com.linkforge.controller;

import com.linkforge.dto.CurrentUserResponse;
import com.linkforge.dto.LoginRequest;
import com.linkforge.dto.LoginResponse;
import com.linkforge.service.LoginService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LoginController {

    private final LoginService login;

    public LoginController(LoginService login) {
        this.login = login;
    }

    @Operation(operationId = "login", tags = "Accounts", summary = "Obtain an access token", description = """
            Public. Copy accessToken into Authorize without the Bearer prefix. The signed token expires after
            expiresIn seconds. No cookie or refresh token is issued.
            """)
    @PostMapping(path = "/api/v1/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LoginResponse> login(@RequestBody LoginRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache").body(login.login(request));
    }

    @Operation(operationId = "currentUser", tags = "Accounts", summary = "Read your profile", description = """
            Returns the existing account identified by the verified JWT subject.
            """)
    @GetMapping(path = "/api/v1/auth/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CurrentUserResponse> currentUser(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(login.currentUser(Long.parseLong(jwt.getSubject())));
    }
}
