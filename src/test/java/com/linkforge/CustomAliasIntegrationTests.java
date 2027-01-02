package com.linkforge;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.util.ShortCodeGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class CustomAliasIntegrationTests {

    private static final String URLS = "/api/v1/urls";
    private final String fixture = "aliases-" + UUID.randomUUID();
    private final String suffix = fixture.substring(fixture.length() - 6);
    private final String destination = "https://example.test/" + fixture + "/";

    @Autowired
    private AuthService auth;
    @Autowired
    private AccessTokenService tokens;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper mapper;
    @MockitoSpyBean
    private ShortCodeGenerator generator;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM urls WHERE original_url LIKE ?", destination + "%");
        jdbc.update("DELETE FROM users WHERE email LIKE ?", fixture + "-%@example.test");
    }

    @Test
    void bothRandomRequestsAndCaseSensitiveCustomAliasesShareTheSamePersonalListing() throws Exception {
        long owner = register("owner");
        long other = register("other");
        String token = bearer(owner);
        String otherToken = bearer(other);
        String random = created(postUrl(token, Map.of("originalUrl", destination + "random")));
        Map<String, Object> explicitNull = new LinkedHashMap<>();
        explicitNull.put("originalUrl", destination + "null");
        explicitNull.put("customAlias", null);
        String explicitRandom = created(postUrl(token, explicitNull));
        assertThat(List.of(random, explicitRandom)).allMatch(code -> code.matches("[A-Za-z0-9]{7}"));

        String alias = "My-Link_" + suffix;
        String lower = "my-link_" + suffix;
        String target = destination + "a%2Fb?q=a%2Bb#part";
        assertThat(created(postUrl(token, Map.of("originalUrl", target, "customAlias", alias,
                "ownerId", other, "userId", other)))).isEqualTo(alias);
        assertThat(created(postUrl(token, Map.of("originalUrl", destination + "lower", "customAlias", lower))))
                .isEqualTo(lower);
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, alias))
                .isEqualTo(owner);

        redirect(alias, target);
        redirect(lower, destination + "lower");
        redirect(random, destination + "random");
        mvc.perform(get(URI.create("/" + alias.replace("-", "%2D"))))
                .andExpect(status().isFound()).andExpect(header().string(HttpHeaders.LOCATION, target));
        mvc.perform(get(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.shortCode").value(alias))
                .andExpect(jsonPath("$.originalUrl").value(target))
                .andExpect(jsonPath("$.owner").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist());
        assertPrivateNotFound(otherToken, alias);
        mvc.perform(get(URLS + "/" + alias)).andExpect(status().isUnauthorized());
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[*].shortCode", org.hamcrest.Matchers.containsInAnyOrder(
                        random, explicitRandom, alias, lower)));
    }

    @Test
    void conflictsAreGlobalAndDoNotDiscloseTheOccupiedDestination() throws Exception {
        long owner = register("owner");
        long other = register("other");
        String token = bearer(owner);
        String otherToken = bearer(other);
        String alias = "taken-" + suffix;
        var request = Map.of("originalUrl", destination + "private-target", "customAlias", alias);
        created(postUrl(token, request));
        for (String caller : List.of(token, otherToken)) {
            problem(postUrl(caller, request), 409, "ALIAS_ALREADY_EXISTS")
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("private-target"))));
        }
        String random = created(postUrl(token, Map.of("originalUrl", destination + "random")));
        problem(postUrl(otherToken, Map.of("originalUrl", destination + "blocked", "customAlias", random)),
                409, "ALIAS_ALREADY_EXISTS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE original_url LIKE ?", Long.class,
                destination + "%")).isEqualTo(2L);
    }

    @Test
    void randomAllocationRetriesAfterHittingACustomAliasAndPreservesOwner() throws Exception {
        long owner = register("owner");
        long other = register("other");
        String taken = "A" + suffix;
        String replacement = "B" + suffix;
        created(postUrl(bearer(owner), Map.of("originalUrl", destination + "custom", "customAlias", taken)));
        doReturn(taken, replacement).when(generator).generate();
        assertThat(created(postUrl(bearer(other), Map.of("originalUrl", destination + "random"))))
                .isEqualTo(replacement);
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, taken))
                .isEqualTo(owner);
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, replacement))
                .isEqualTo(other);
        verify(generator, times(2)).generate();
    }

    @Test
    void reservedLegacyCodesStillRedirectAndNewInvalidOrAnonymousRequestsDoNotWrite() throws Exception {
        long owner = register("owner");
        String token = bearer(owner);
        String legacy = "FaViCoN";
        jdbc.update("INSERT INTO urls (short_code, original_url, created_at) VALUES (?, ?, now())",
                legacy, destination + "legacy");
        redirect(legacy, destination + "legacy");
        String target = destination + "blocked";
        for (String invalid : List.of("", "   ", "ab", "a/b")) {
            problem(postUrl(token, Map.of("originalUrl", target, "customAlias", invalid)), 400, "INVALID_ALIAS");
        }
        for (String reserved : List.of("favicon", "SWAGGER", "v3")) {
            problem(postUrl(token, Map.of("originalUrl", target, "customAlias", reserved)), 400, "RESERVED_ALIAS");
        }
        mvc.perform(post(URLS).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("originalUrl", target, "customAlias", "open-test"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(URI.create("/open%2Ftest"))).andExpect(status().isBadRequest());
        mvc.perform(get("/error")).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE original_url = ?", Long.class, target))
                .isZero();
    }

    @Test
    void concurrentRequestsForOneAliasCommitExactlyOneOwner() throws Exception {
        long alice = register("alice");
        long bob = register("bob");
        String aliceToken = bearer(alice);
        String bobToken = bearer(bob);
        String alias = "race-" + suffix;
        var start = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var a = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return postUrl(aliceToken, Map.of("originalUrl", destination + "alice", "customAlias", alias)).andReturn();
            });
            var b = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return postUrl(bobToken, Map.of("originalUrl", destination + "bob", "customAlias", alias)).andReturn();
            });
            var first = a.get(25, TimeUnit.SECONDS).getResponse();
            var second = b.get(25, TimeUnit.SECONDS).getResponse();
            assertThat(List.of(first.getStatus(), second.getStatus())).containsExactlyInAnyOrder(201, 409);
            var loser = first.getStatus() == 409 ? first : second;
            assertThat(mapper.readTree(loser.getContentAsString()).get("errorCode").asString())
                    .isEqualTo("ALIAS_ALREADY_EXISTS");
            assertThat(jdbc.queryForList("SELECT user_id FROM urls WHERE short_code = ?", Long.class, alias))
                    .containsExactly(first.getStatus() == 201 ? alice : bob);
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void cleanupPreservesAnUnrelatedAliasAndAccount() throws Exception {
        String email = "unrelated-" + UUID.randomUUID() + "@example.test";
        String unrelated = "https://example.test/unrelated/" + UUID.randomUUID();
        long other = auth.register(new RegisterRequest("Unrelated Alias Fixture", email,
                "fixture-passphrase-only")).id();
        String alias = "other-" + suffix;
        try {
            created(postUrl(bearer(other), Map.of("originalUrl", unrelated, "customAlias", alias)));
            created(postUrl(bearer(register("cleanup")),
                    Map.of("originalUrl", destination + "cleanup", "customAlias", "clean-" + suffix)));
            cleanup();
            assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, alias))
                    .isEqualTo(other);
            assertThat(jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email)).isEqualTo(other);
        } finally {
            jdbc.update("DELETE FROM urls WHERE original_url = ? AND user_id = ?", unrelated, other);
            jdbc.update("DELETE FROM users WHERE email = ? AND id = ?", email, other);
        }
    }

    private long register(String name) {
        return auth.register(new RegisterRequest("Alias Fixture", fixture + "-" + name + "@example.test",
                "fixture-passphrase-only")).id();
    }

    private String bearer(long owner) {
        return "Bearer " + tokens.issue(owner).accessToken();
    }

    private ResultActions postUrl(String authorization, Map<String, ?> payload) throws Exception {
        return mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, authorization)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(payload)));
    }

    private String created(ResultActions result) throws Exception {
        MvcResult response = result.andExpect(status().isCreated()).andReturn();
        return mapper.readTree(response.getResponse().getContentAsString()).get("shortCode").asString();
    }

    private static ResultActions problem(ResultActions result, int statusCode, String code) throws Exception {
        return result.andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value(code)).andExpect(jsonPath("$.instance").value(URLS));
    }

    private void redirect(String alias, String target) throws Exception {
        mvc.perform(get("/" + alias)).andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, target))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string(""));
    }

    private void assertPrivateNotFound(String token, String alias) throws Exception {
        mvc.perform(get(URLS + "/" + alias).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("URL_NOT_FOUND"));
    }
}
