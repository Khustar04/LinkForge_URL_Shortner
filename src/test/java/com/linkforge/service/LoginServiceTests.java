package com.linkforge.service;

import com.linkforge.dto.LoginRequest;
import com.linkforge.dto.LoginResponse;
import com.linkforge.exception.AuthenticationFailure;
import com.linkforge.exception.AuthenticationFailure.Reason;
import com.linkforge.repository.UserRepository;
import com.linkforge.security.AccessTokenService;
import com.linkforge.security.AccountPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginServiceTests {

    @Mock
    private AuthenticationManager authentication;

    @Mock
    private AccessTokenService tokens;

    @Mock
    private UserRepository users;

    private LoginService service;

    @BeforeEach
    void setup() {
        service = new LoginService(authentication, tokens, users);
    }

    @Test
    void normalizesEmailAndUsesTheExactPasswordAndStableAuthenticatedId() {
        String submittedPassword = "  pass 🐚  ";
        when(authentication.authenticate(any())).thenAnswer(call -> {
            var input = (UsernamePasswordAuthenticationToken) call.getArgument(0);
            assertThat(input.getName()).isEqualTo("person@example.test");
            assertThat(submittedPassword.equals(input.getCredentials())).isTrue();
            var user = new AccountPrincipal(42, "person@example.test", "hash-fixture");
            return UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
        });
        var response = new LoginResponse("test-token-fixture", "Bearer", 900);
        when(tokens.issue(42)).thenReturn(response);
        assertThat(service.login(new LoginRequest(" PERSON@EXAMPLE.TEST ", submittedPassword))).isSameAs(response);
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"malformed", "a@bad-domain"})
    void rejectsInvalidEmail(String email) {
        assertFailure(new LoginRequest(email, "password-fixture"), Reason.INVALID_LOGIN_REQUEST);
        verifyNoInteractions(authentication, tokens, users);
    }

    @ParameterizedTest(name = "invalid password input {index}")
    @NullAndEmptySource
    @ValueSource(strings = {"🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂a"})
    void rejectsMissingOrOverlongPassword(String password) {
        assertFailure(new LoginRequest("person@example.test", password), Reason.INVALID_LOGIN_REQUEST);
        verifyNoInteractions(authentication, tokens, users);
    }

    @Test
    void badCredentialsNeverIssueAToken() {
        when(authentication.authenticate(any())).thenThrow(new BadCredentialsException("internal"));
        assertFailure(new LoginRequest("person@example.test", "short but well formed"), Reason.INVALID_CREDENTIALS);
        verifyNoInteractions(tokens, users);
    }

    @Test
    void databaseFailureEscapesForCentralizedHandling() {
        var database = new CannotGetJdbcConnectionException("test unavailable");
        var failure = new InternalAuthenticationServiceException("internal", database);
        when(authentication.authenticate(any())).thenThrow(failure);
        assertThatThrownBy(() -> service.login(new LoginRequest("person@example.test", "password-fixture")))
                .isSameAs(failure);
        verifyNoInteractions(tokens, users);
    }

    private void assertFailure(LoginRequest request, Reason reason) {
        assertThatThrownBy(() -> service.login(request)).isInstanceOfSatisfying(AuthenticationFailure.class,
                error -> assertThat(error.getReason()).isEqualTo(reason));
    }
}
