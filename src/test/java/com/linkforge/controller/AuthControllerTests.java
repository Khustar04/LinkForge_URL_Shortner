package com.linkforge.controller;

import java.time.Instant;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.dto.RegisterResponse;
import com.linkforge.exception.RegistrationException;
import com.linkforge.exception.RegistrationException.Reason;
import com.linkforge.service.AuthService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
@WebMvcTest(AuthController.class)
class AuthControllerTests {

    private static final String PATH = "/api/v1/auth/register";
    private static final RegisterRequest REQUEST = new RegisterRequest("Example Person", "person@example.test",
            "fixture-private-marker");
    private static final String JSON = """
            {"name":"Example Person","email":"person@example.test","password":"fixture-private-marker"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoBean
    private AuthService service;

    @Test
    void returnsOnlyPublicFieldsWith201() throws Exception {
        when(service.register(REQUEST)).thenReturn(
                new RegisterResponse(9L, "Example Person", "person@example.test", Instant.parse("2026-12-06T07:30:00Z")));

        mvc.perform(jsonPost(JSON)).andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"id":9,"name":"Example Person","email":"person@example.test","createdAt":"2026-12-06T07:30:00Z"}
                        """, JsonCompareMode.STRICT))
                .andExpect(header().doesNotExist("Location"));
    }

    @Test
    void requestSerializationAndStringRepresentationOmitPassword() {
        var serialized = mapper.readTree(mapper.writeValueAsString(REQUEST));
        assertThat(serialized.has("password")).isFalse();
        assertThat(REQUEST.toString().contains(REQUEST.password())).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    void mapsRegistrationErrorsToSafeProblems(Reason reason) throws Exception {
        when(service.register(any())).thenThrow(new RegistrationException(reason));
        problem(jsonPost(JSON), reason == Reason.EMAIL_ALREADY_EXISTS ? 409 : 400, reason.name());
    }

    @Test
    void malformedJsonReturns400WithoutCallingTheService() throws Exception {
        problem(jsonPost("{\"password\":\"fixture-private-marker\""), 400, "MALFORMED_JSON");
        verifyNoInteractions(service);
    }

    @Test
    void unsupportedMediaTypeReturns415WithoutCallingTheService() throws Exception {
        problem(post(PATH).contentType(MediaType.TEXT_PLAIN).content(JSON), 415, "UNSUPPORTED_MEDIA_TYPE");
        verifyNoInteractions(service);
    }

    @Test
    void unexpectedFailureOmitsTheExceptionDetails() throws Exception {
        when(service.register(any())).thenThrow(new IllegalStateException("fixture-private-marker"));
        problem(jsonPost(JSON), 500, "INTERNAL_ERROR");
    }

    private static MockHttpServletRequestBuilder jsonPost(String payload) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content(payload);
    }

    private void problem(MockHttpServletRequestBuilder request, int statusCode, String errorCode) throws Exception {
        mvc.perform(request.queryParam("marker", "fixture-private-marker"))
                .andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.errorCode").value(errorCode))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(not(containsString("fixture-private-marker"))))
                .andExpect(content().string(not(containsString("person@example.test"))));
    }
}
