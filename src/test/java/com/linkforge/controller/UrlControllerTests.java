package com.linkforge.controller;

import java.time.Clock;
import java.time.Instant;

import com.linkforge.entity.Url;
import com.linkforge.entity.User;
import com.linkforge.repository.UserRepository;
import com.linkforge.repository.UrlRepository;
import com.linkforge.service.CurrentAccountService;
import com.linkforge.service.UrlService;
import com.linkforge.util.ShortCodeGenerator;
import org.junit.jupiter.api.Test;
import com.linkforge.cache.RedirectCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WithApiSecurity
@WebMvcTest(controllers = UrlController.class, properties = "app.base-url=https://go.example/")
@Import({UrlService.class, CurrentAccountService.class})
class UrlControllerTests {

    private static final String ENDPOINT = "/api/v1/urls";
    private static final String VALID_REQUEST = """
            {"originalUrl":"https://example.com/blog/java"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UrlRepository repository;

    @MockitoBean
    private UserRepository users;

    @Autowired
    private JwtDecoder decoder;

    @MockitoBean
    private ShortCodeGenerator shortCodes;

    @MockitoBean
    private PlatformTransactionManager transactions;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private RedirectCache redirectCache;

    @BeforeEach
    void authenticateFixture() {
        when(decoder.decode("fixture-token")).thenReturn(Jwt.withTokenValue("fixture-token")
                .header("alg", "HS256").subject("42").build());
        when(users.existsById(42L)).thenReturn(true);
        when(clock.instant()).thenReturn(Instant.parse("2026-12-05T06:00:00Z"));
    }

    @Test
    void createsAUrlWithTheExpectedJsonAndIgnoresHostHeaders() throws Exception {
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(users.getReferenceById(42L)).thenReturn(new User("Owner Fixture", "owner@example.test", "hash-fixture"));
        when(shortCodes.generate()).thenReturn("aB7xK9p");
        when(repository.saveAndFlush(any(Url.class))).thenAnswer(invocation -> {
            Url url = invocation.getArgument(0);
            ReflectionTestUtils.setField(url, "createdAt", Instant.parse("2026-12-05T06:00:00Z"));
            return url;
        });

        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.HOST, "untrusted.example")
                        .header("X-Forwarded-Host", "forwarded.example")
                        .content(VALID_REQUEST))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {
                            "originalUrl": "https://example.com/blog/java",
                            "shortCode": "aB7xK9p",
                            "shortUrl": "https://go.example/aB7xK9p",
                            "createdAt": "2026-12-05T06:00:00Z",
                            "expiresAt": null,
                            "status": "ACTIVE"
                        }
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "true", "{}", "[]", "\"bad timestamp\"", "\"2027-01-01T00:00:00\""})
    void rejectsInvalidExpirationWithoutPersistence(String expirationJson) throws Exception {
        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com\",\"expiresAt\":" + expirationJson + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_EXPIRATION"))
                .andExpect(jsonPath("$.instance").value(ENDPOINT));
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"originalUrl\":null}", "{\"originalUrl\":\"\"}", "{\"originalUrl\":\"   \"}",
            "{\"originalUrl\":\"javascript:alert(1)\"}", "{\"originalUrl\":\"https:/example.com\"}"
    })
    void rejectsInvalidRequests(String body) throws Exception {
        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_URL"));
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @Test
    void malformedJsonDoesNotReachPersistence() throws Exception {
        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON).content("{\"originalUrl\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_JSON"));
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @Test
    void rejectsExcessivelyLongUrls() throws Exception {
        String body = "{\"originalUrl\":\"https://example.com/" + "a".repeat(2048) + "\"}";

        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_URL"));
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @Test
    void exhaustedCollisionsReturnServiceUnavailableWithASafeMessage() throws Exception {
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(users.getReferenceById(42L)).thenReturn(new User("Owner Fixture", "owner@example.test", "hash-fixture"));
        when(shortCodes.generate()).thenReturn("retry01", "retry02", "retry03", "retry04", "retry05");
        ServerErrorMessage details = mock(ServerErrorMessage.class);
        when(details.getSQLState()).thenReturn("23505");
        when(details.getConstraint()).thenReturn("urls_short_code_key");
        var collision = new DataIntegrityViolationException("Database detail", new PSQLException(details));
        when(repository.saveAndFlush(any(Url.class))).thenThrow(collision);

        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Could not allocate a short code. Please try again."));
    }

    private static MockHttpServletRequestBuilder authenticatedPost() {
        return post(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer fixture-token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "true", "[]", "{}"})
    void rejectsNonStringAliasJsonBeforePersistence(String aliasJson) throws Exception {
        mockMvc.perform(authenticatedPost().contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com\",\"customAlias\":" + aliasJson + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.instance").value(ENDPOINT));
        verifyNoInteractions(shortCodes, repository, transactions);
    }
}
