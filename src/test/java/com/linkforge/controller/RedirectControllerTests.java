package com.linkforge.controller;

import java.net.URI;

import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WithApiSecurity
@WebMvcTest(RedirectController.class)
class RedirectControllerTests {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UrlService service;

    @Test
    void redirectsWithTheExactLocationAndEmptyBody() throws Exception {
        String destination = "https://example.com/a%2Fb?q=a%2Bb&lang=en#part";
        when(service.resolveRedirect("aB12345")).thenReturn(new UrlService.ResolvedRedirect(1L, URI.create(destination), java.time.Instant.EPOCH));
        mvc.perform(get("/aB12345"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, destination))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(new byte[0]));
    }

    @Test
    void missingCodeReturnsNotFound() throws Exception {
        when(service.resolveRedirect("missing")).thenThrow(new UrlNotFoundException());
        mvc.perform(get("/missing")).andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/ab", "/abcdefghijklmnopq", "/abc.123", "/abc+123"})
    void malformedPathsDoNotReachService(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }
}
