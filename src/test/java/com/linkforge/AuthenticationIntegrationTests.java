package com.linkforge;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.linkforge.repository.UserRepository;
import com.linkforge.security.JwtPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AuthenticationIntegrationTests.PrivateProbe.class)
class AuthenticationIntegrationTests {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String ME = "/api/v1/auth/me";
    private static final String PASSWORD = "  fixture password 🐚  ";

    private final String prefix = "jwt-it-" + UUID.randomUUID();
    private final String destination = "https://example.test/" + prefix + "/a%2Fb?q=a%2Bb#end";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Clock clock;

    @Autowired
    private JwtEncoder encoder;

    @Autowired
    private JwtPolicy policy;

    @MockitoSpyBean
    private UserRepository users;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM urls WHERE original_url = ?", destination);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", prefix + "-%@example.test");
    }

    @Test
    void realLoginAndBearerTokenIdentifyOnlyTheSignedInAccountWithoutASession() throws Exception {
        String alice = email("alice");
        String bob = email("bob");
        long aliceId = register(alice, "Alice Fixture");
        long bobId = register(bob, "Bob Fixture");
        String originalHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, aliceId);

        var result = login(" " + alice.toUpperCase(Locale.ROOT) + " ", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(jsonPath("$.expiresIn").value(policy.lifetime().toSeconds()))
                .andReturn();
        assertStateless(result);
        String accessToken = mapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asString();

        var profile = mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .queryParam("id", Long.toString(bobId)).queryParam("email", bob))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.id").value(aliceId))
                .andExpect(jsonPath("$.name").value("Alice Fixture"))
                .andExpect(jsonPath("$.email").value(alice))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();
        assertStateless(profile);
        assertThat(originalHash.equals(jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?",
                String.class, aliceId))).isTrue();
    }

    @Test
    void badPasswordAndUnknownEmailHaveIdenticalPublicResponses() throws Exception {
        String email = email("known");
        register(email, "Known Fixture");
        var wrong = problem(login(email, PASSWORD.strip()), 401, "INVALID_CREDENTIALS", LOGIN)
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn();
        var missing = problem(login(email("absent"), PASSWORD), 401, "INVALID_CREDENTIALS", LOGIN)
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn();
        assertThat(wrong.getResponse().getContentAsString()).isEqualTo(missing.getResponse().getContentAsString());
        assertStateless(wrong);
        assertStateless(missing);
    }

    @Test
    void bearerFailuresProvideSafeDistinctProblemsAndChallenges() throws Exception {
        assertStateless(problem(mvc.perform(get(ME)), 401, "AUTHENTICATION_REQUIRED", ME)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer")).andReturn());
        var malformed = invalidBearer("fixture-not-a-jwt");
        assertThat(malformed.getResponse().getContentAsString()).doesNotContain("fixture-not-a-jwt");
        Instant now = clock.instant();
        invalidBearer(sign(1, now.minusSeconds(120), now.minusSeconds(60)));
        invalidBearer(sign(Long.MAX_VALUE, now, now.plusSeconds(60)));
    }

    @Test
    void verifiedTokenDoesNotExposeUnlistedControllerEvenOnAShortCodeShapedPath() throws Exception {
        long userId = register(email("viewer"), "Viewer Fixture");
        Instant now = clock.instant();
        String token = sign(userId, now, now.plusSeconds(60));

        problem(mvc.perform(get("/future1")), 401, "AUTHENTICATION_REQUIRED", "/future1");
        problem(mvc.perform(get("/future1").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
                403, "ACCESS_DENIED", "/future1");
        problem(mvc.perform(get("/future-house")), 401, "AUTHENTICATION_REQUIRED", "/future-house");
        problem(mvc.perform(get("/future-house").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
                403, "ACCESS_DENIED", "/future-house");
        mvc.perform(get(URI.create("/future%2Dhouse"))).andExpect(status().isUnauthorized());
        problem(mvc.perform(get("/no.such.route")), 404, "RESOURCE_NOT_FOUND", "/no.such.route");
        problem(mvc.perform(get("/no-such-route")), 404, "URL_NOT_FOUND", "/no-such-route");
    }

    @Test
    void healthAndRedirectRemainPublicAndProtectedCreationKeepsMvcErrors() throws Exception {
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk());
        long userId = register(email("url-owner"), "URL Owner Fixture");
        Instant now = clock.instant();
        String authorization = "Bearer " + sign(userId, now, now.plusSeconds(60));
        String json = mapper.writeValueAsString(Map.of("originalUrl", destination));
        var created = mvc.perform(post("/api/v1/urls").header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated()).andReturn();
        String shortCode = mapper.readTree(created.getResponse().getContentAsString()).get("shortCode").asString();
        mvc.perform(get("/" + shortCode)).andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, destination))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        problem(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/urls")),
                405, "METHOD_NOT_ALLOWED", "/api/v1/urls")
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("POST")))
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")));
        problem(mvc.perform(post("/api/v1/urls").header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.TEXT_PLAIN).content(json)),
                415, "UNSUPPORTED_MEDIA_TYPE", "/api/v1/urls");
    }

    @Test
    void databaseUnavailableDuringAuthenticationRemains503() throws Exception {
        String email = email("db");
        doThrow(new CannotGetJdbcConnectionException("fixture-private-infrastructure-details"))
                .when(users).findByEmail(email);
        var failure = problem(login(email, PASSWORD), 503, "DATABASE_UNAVAILABLE", LOGIN)
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn();
        assertThat(failure.getResponse().getContentAsString()).doesNotContain("fixture-private-infrastructure-details");
    }

    private long register(String email, String name) throws Exception {
        var response = mvc.perform(post(REGISTER).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", email, "name", name, "password", PASSWORD))))
                .andExpect(status().isCreated()).andReturn();
        assertStateless(response);
        return mapper.readTree(response.getResponse().getContentAsString()).get("id").asLong();
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String sign(long userId, Instant issued, Instant expires) {
        var claims = JwtClaimsSet.builder().subject(Long.toString(userId)).issuer(policy.issuer())
                .audience(List.of(policy.audience())).issuedAt(issued).expiresAt(expires).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type("at+jwt").build(),
                claims)).getTokenValue();
    }

    private MvcResult invalidBearer(String token) throws Exception {
        var result = problem(mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
                401, "INVALID_TOKEN", ME)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn();
        assertStateless(result);
        assertThat(result.getResponse().getContentAsString().contains(token)).isFalse();
        return result;
    }

    private static ResultActions problem(ResultActions result, int statusCode, String code, String instance)
            throws Exception {
        return result.andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.instance").value(instance))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.errorCode").value(code));
    }

    private static void assertStateless(MvcResult result) {
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    private String email(String suffix) {
        return prefix + "-" + suffix + "@example.test";
    }

    @TestComponent
    @RestController
    static class PrivateProbe {

        @GetMapping({"/future1", "/future-house"})
        String probe() {
            return "must stay private";
        }
    }
}
