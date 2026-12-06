package com.linkforge.service;

import com.linkforge.dto.CurrentUserResponse;
import com.linkforge.dto.LoginRequest;
import com.linkforge.dto.LoginResponse;
import com.linkforge.exception.AuthenticationFailure;
import com.linkforge.exception.AuthenticationFailure.Reason;
import com.linkforge.exception.RegistrationException;
import com.linkforge.repository.UserRepository;
import com.linkforge.security.AccessTokenService;
import com.linkforge.security.AccountPrincipal;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
public class LoginService {

    private final AuthenticationManager authentication;
    private final AccessTokenService tokens;
    private final UserRepository users;

    public LoginService(AuthenticationManager authentication, AccessTokenService tokens, UserRepository users) {
        this.authentication = authentication;
        this.tokens = tokens;
        this.users = users;
    }

    public LoginResponse login(LoginRequest request) {
        String email;
        try {
            email = AuthService.normalizeEmail(request.email());
        } catch (RegistrationException ignored) {
            throw new AuthenticationFailure(Reason.INVALID_LOGIN_REQUEST);
        }
        if (!AuthService.isBcryptInput(request.password())) {
            throw new AuthenticationFailure(Reason.INVALID_LOGIN_REQUEST);
        }
        AccountPrincipal account;
        try {
            var credentials = UsernamePasswordAuthenticationToken.unauthenticated(email, request.password());
            var result = authentication.authenticate(credentials);
            account = (AccountPrincipal) result.getPrincipal();
        } catch (BadCredentialsException ignored) {
            throw new AuthenticationFailure(Reason.INVALID_CREDENTIALS);
        }
        return tokens.issue(account.userId());
    }

    public CurrentUserResponse currentUser(long userId) {
        var user = users.findById(userId).orElseThrow(() -> new AuthenticationFailure(Reason.INVALID_TOKEN));
        return new CurrentUserResponse(user.getId(), user.getName(), user.getEmail(), user.getCreatedAt());
    }
}
