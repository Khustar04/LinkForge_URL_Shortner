package com.linkforge.controller;

import com.linkforge.dto.LoginRequest;
import com.linkforge.dto.LoginResponse;
import com.linkforge.exception.AuthenticationFailure;
import com.linkforge.exception.AuthenticationFailure.Reason;
import com.linkforge.service.LoginService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WithApiSecurity
@WebMvcTest(LoginController.class)
class LoginControllerTests {

    private static final String PATH = "/api/v1/auth/login";
    private static final String JSON = """
            {"email":"person@example.test","password":"private-fixture"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoBean
    private LoginService login;

    @Test
    void successHasOnlyTokenContractAndCachingHeaders() throws Exception {
        when(login.login(any())).thenReturn(new LoginResponse("sample-token-fixture", "Bearer", 120));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.accessToken").value("sample-token-fixture"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(120))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void credentialsAreOmittedFromRequestLoggingAndSerialization() {
        var request = new LoginRequest("person@example.test", "private-fixture");
        assertThat(request.toString().contains(request.password())).isFalse();
        assertThat(mapper.readTree(mapper.writeValueAsString(request)).has("password")).isFalse();
    }

    @Test
    void invalidFieldsHaveGenericProblem() throws Exception {
        when(login.login(any())).thenThrow(new AuthenticationFailure(Reason.INVALID_LOGIN_REQUEST));
        mvc.perform(post(PATH).queryParam("sample", "private-fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.errorCode").value("INVALID_LOGIN_REQUEST"))
                .andExpect(content().string(not(containsString("private-fixture"))));
    }

    @Test
    void unreadableJsonKeepsTheMvcErrorAndDisablesCaching() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_JSON"));
        verifyNoInteractions(login);
    }
}
