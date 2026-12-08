package com.linkforge.controller;

import java.sql.SQLException;

import com.linkforge.exception.InvalidUrlException;
import com.linkforge.exception.ShortCodeGenerationException;
import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.CannotCreateTransactionException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WithApiSecurity
@WebMvcTest({UrlController.class, RedirectController.class})
class GlobalExceptionHandlerTests {

    private static final String PATH = "/api/v1/urls";
    private static final String PRIVATE = "private-marker";
    private static final String INTERNAL = "SELECT password FROM private_table " + PRIVATE;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UrlService service;

    @Autowired
    private JwtDecoder decoder;

    @BeforeEach
    void authenticateFixture() {
        when(decoder.decode("fixture-token")).thenReturn(Jwt.withTokenValue("fixture-token")
                .header("alg", "HS256").subject("42").build());
    }

    @Test
    void invalidDestination() throws Exception {
        when(service.create(42L, PRIVATE, null, null)).thenThrow(new InvalidUrlException());
        problem(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"originalUrl\":\"private-marker\"}"),
                PATH, 400, "INVALID_URL");
    }

    @Test
    void unreadableJson() throws Exception {
        problem(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{private-marker"), PATH, 400, "MALFORMED_JSON");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/bad.code", "/api/v1/no/such/resource"})
    void unmatchedPath(String path) throws Exception {
        problem(get(path), path, 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void missingRecord() throws Exception {
        when(service.resolveOriginalUrl("missing")).thenThrow(new UrlNotFoundException());
        problem(get("/missing"), "/missing", 404, "URL_NOT_FOUND");
    }

    @Test
    void methodNotAllowed() throws Exception {
        problem(put(PATH), PATH, 405, "METHOD_NOT_ALLOWED")
                .andExpect(header().string("Allow", containsString("POST")))
                .andExpect(header().string("Allow", containsString("GET")));
    }

    @Test
    void unsupportedContentType() throws Exception {
        problem(post(PATH).contentType(MediaType.TEXT_PLAIN).content(PRIVATE), PATH, 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unacceptableResponseType() throws Exception {
        problem(post(PATH).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_XML),
                PATH, 406, "REQUEST_ERROR");
    }

    @Test
    void exhaustedRetries() throws Exception {
        when(service.create(42L, "https://example.com", null, null)).thenThrow(new ShortCodeGenerationException());
        problem(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"originalUrl\":\"https://example.com\"}"),
                PATH, 503, "SHORT_CODE_GENERATION_FAILED");
    }

    @Test
    void wrappedConnectionFailure() throws Exception {
        when(service.resolveOriginalUrl("failure")).thenThrow(new CannotCreateTransactionException(INTERNAL,
                new SQLException(INTERNAL, "08006")));
        problem(get("/failure"), "/failure", 503, "DATABASE_UNAVAILABLE");
    }

    @Test
    void otherDatabaseFailuresAreInternal() throws Exception {
        when(service.resolveOriginalUrl("failure")).thenThrow(new DataIntegrityViolationException(INTERNAL,
                new SQLException(INTERNAL, "23505")));
        problem(get("/failure"), "/failure", 500, "INTERNAL_ERROR");
    }

    @Test
    void unexpectedIllegalArgumentDoesNotBecomeClientError() throws Exception {
        when(service.resolveOriginalUrl("failure")).thenThrow(new IllegalArgumentException(INTERNAL));
        problem(get("/failure"), "/failure", 500, "INTERNAL_ERROR");
    }

    private ResultActions problem(MockHttpServletRequestBuilder request, String path, int status, String code)
            throws Exception {
        if (PATH.equals(path)) {
            request.header("Authorization", "Bearer fixture-token");
        }
        return mvc.perform(request.queryParam("token", PRIVATE))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(path))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.errorCode").value(code))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(jsonPath("$.exception").doesNotExist())
                .andExpect(content().string(not(containsString(PRIVATE))))
                .andExpect(content().string(not(containsString("SELECT"))));
    }
}
