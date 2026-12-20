package com.linkforge;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.security.AccessTokenService;
import com.linkforge.security.JwtPolicy;
import com.linkforge.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class UrlOwnershipIntegrationTests {

    private static final String URLS = "/api/v1/urls";
    private static final String LEGACY_CODE = "V3Anon1";
    private static final String CASE_CODE = "V3CaSe1";
    private final String fixture = "ownership-" + UUID.randomUUID();
    private final String destination = "https://example.test/" + fixture;

    @Autowired
    private AuthService auth;

    @Autowired
    private AccessTokenService tokens;

    @Autowired
    private Clock clock;

    @Autowired
    private JwtEncoder encoder;

    @Autowired
    private JwtPolicy policy;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @AfterEach
    void cleanFixtures() {
        jdbc.update("DELETE FROM urls WHERE original_url LIKE ?", destination + "/%");
        jdbc.update("DELETE FROM users WHERE email LIKE ?", fixture + "-%@example.test");
    }

    @Test
    void authenticatedCreationUsesOnlyTheVerifiedSubjectAndKeepsPublicRedirect() throws Exception {
        long alice = register("alice");
        long bob = register("bob");
        String target = destination + "/a%2Fb?q=a%2Bb#part";
        var created = mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, bearer(alice))
                        .queryParam("ownerId", Long.toString(bob)).queryParam("email", fixture + "-bob@example.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("originalUrl", target, "ownerId", bob, "userId", bob,
                                "email", fixture + "-bob@example.test"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalUrl").value(target))
                .andExpect(jsonPath("$.ownerId").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andReturn();
        String code = mapper.readTree(created.getResponse().getContentAsString()).get("shortCode").asString();
        assertThat(code).matches("[0-9A-Za-z]{7}");
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, code))
                .isEqualTo(alice);
        assertRedirect(code, target);

        problem(mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"originalUrl\":\"file:///fixture\"}")),
                400, "INVALID_URL", URLS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE user_id = ?", Long.class, alice)).isEqualTo(1);
    }

    @Test
    void privateRoutesRequireAuthenticationAndRejectUnusableTokens() throws Exception {
        var body = mapper.writeValueAsString(Map.of("originalUrl", destination + "/blocked"));
        problem(mvc.perform(post(URLS).contentType(MediaType.APPLICATION_JSON).content(body)),
                401, "AUTHENTICATION_REQUIRED", URLS)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        problem(mvc.perform(get(URLS)), 401, "AUTHENTICATION_REQUIRED", URLS);
        problem(mvc.perform(get(URLS + "/" + CASE_CODE)),
                401, "AUTHENTICATION_REQUIRED", URLS + "/" + CASE_CODE);
        problem(mvc.perform(get(URLS + "/bad.code")), 404, "RESOURCE_NOT_FOUND", URLS + "/bad.code");

        for (String invalid : List.of("Bearer fixture-not-a-jwt", expiredBearer(), bearer(Long.MAX_VALUE))) {
            problem(mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, invalid)
                            .contentType(MediaType.APPLICATION_JSON).content(body)),
                    401, "INVALID_TOKEN", URLS)
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
            problem(mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, invalid)), 401, "INVALID_TOKEN", URLS);
            problem(mvc.perform(get(URLS + "/" + CASE_CODE).header(HttpHeaders.AUTHORIZATION, invalid)),
                    401, "INVALID_TOKEN", URLS + "/" + CASE_CODE);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls WHERE original_url = ?", Long.class,
                destination + "/blocked")).isZero();
    }

    @Test
    void paginationUsesOnlyOwnersRowsAndBreaksTimestampTiesByDescendingId() throws Exception {
        long alice = register("alice");
        long bob = register("bob");
        long empty = register("empty");
        String first = create(alice, "first");
        String second = create(alice, "second");
        String other = create(bob, "other");
        seedLink(LEGACY_CODE, destination + "/legacy", null);
        jdbc.update("UPDATE urls SET created_at = TIMESTAMPTZ '2026-12-06 07:30:00+00' WHERE user_id = ?", alice);

        var defaultPage = mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(alice))
                        .queryParam("userId", Long.toString(bob)).queryParam("sort", "id,asc"))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].shortCode").value(second))
                .andExpect(jsonPath("$.content[1].shortCode").value(first))
                .andExpect(jsonPath("$.content[0].owner").doesNotExist())
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist()).andReturn();
        assertThat(defaultPage.getResponse().getContentAsString().contains(LEGACY_CODE)).isFalse();

        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(alice)).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(1)).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.content[0].shortCode").value(first));
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].shortCode").value(other));
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(empty)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0)).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(alice)).param("page", "10000").param("size", "100"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(10000))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.content").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"page,-1", "page,10001", "page,99999999999999999", "page,not-a-number", "page,''",
            "size,0", "size,101", "size,-1", "size,2.5"})
    void rejectsInvalidPagination(String key, String value) throws Exception {
        long owner = register("page");
        problem(mvc.perform(get(URLS).header(HttpHeaders.AUTHORIZATION, bearer(owner)).param(key, value)),
                400, "INVALID_PAGINATION", URLS)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    void lookupIsCaseSensitiveAndForeignMissingAndLegacyLinksShareTheSameNotFoundContract() throws Exception {
        long alice = register("alice");
        long bob = register("bob");
        String target = destination + "/owned";
        seedLink(CASE_CODE, target, alice);
        seedLink(LEGACY_CODE, destination + "/legacy", null);
        mvc.perform(get(URLS + "/" + CASE_CODE).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.originalUrl").value(target)).andExpect(jsonPath("$.shortCode").value(CASE_CODE))
                .andExpect(jsonPath("$.shortUrl").isString()).andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.owner").doesNotExist()).andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String details = notFoundDetail(bob, CASE_CODE);
        assertThat(notFoundDetail(alice, "V3CASE1")).isEqualTo(details);
        assertThat(notFoundDetail(alice, LEGACY_CODE)).isEqualTo(details);
        assertRedirect(CASE_CODE, target);
        assertRedirect(LEGACY_CODE, destination + "/legacy");
        assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, LEGACY_CODE))
                .isNull();
    }

    @Test
    void flywayAppliesV3AndForeignKeyRejectsAnUnknownOwner() {
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history
                WHERE success AND version IN ('1', '2', '3') ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2", "3");
        assertThatThrownBy(() -> seedLink("V3NoFK1", destination + "/fk", Long.MAX_VALUE))
                .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .isInstanceOfSatisfying(PSQLException.class, error -> {
                    assertThat(error.getSQLState()).isEqualTo("23503");
                    assertThat(error.getServerErrorMessage().getConstraint()).isEqualTo("urls_user_id_fkey");
                });
    }

    @Test
    void cleanupLeavesUnrelatedUsersAndLinksIntact() throws Exception {
        String unrelatedEmail = "unrelated-" + UUID.randomUUID() + "@example.test";
        String unrelatedUrl = "https://example.test/unrelated/" + UUID.randomUUID();
        long unrelated = auth.register(new RegisterRequest("Unrelated Fixture", unrelatedEmail, "fixture-passphrase-only")).id();
        try {
            seedLink("V3Other", unrelatedUrl, unrelated);
            create(register("cleanup"), "cleanup");
            cleanFixtures();
            assertThat(jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, unrelatedEmail))
                    .isEqualTo(unrelated);
            assertThat(jdbc.queryForObject("SELECT user_id FROM urls WHERE original_url = ?", Long.class, unrelatedUrl))
                    .isEqualTo(unrelated);
        } finally {
            jdbc.update("DELETE FROM urls WHERE original_url = ?", unrelatedUrl);
            jdbc.update("DELETE FROM users WHERE id = ? AND email = ?", unrelated, unrelatedEmail);
        }
    }

    private long register(String suffix) {
        return auth.register(new RegisterRequest("Ownership Fixture", fixture + "-" + suffix + "@example.test",
                "fixture-passphrase-only")).id();
    }

    private String bearer(long owner) {
        return "Bearer " + tokens.issue(owner).accessToken();
    }

    private String expiredBearer() {
        var now = clock.instant();
        var claims = JwtClaimsSet.builder().subject("1").issuer(policy.issuer()).audience(List.of(policy.audience()))
                .issuedAt(now.minusSeconds(120)).expiresAt(now.minusSeconds(60)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type("at+jwt").build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private String create(long owner, String suffix) throws Exception {
        var response = mvc.perform(post(URLS).header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("originalUrl", destination + "/" + suffix))))
                .andExpect(status().isCreated()).andReturn();
        return mapper.readTree(response.getResponse().getContentAsString()).get("shortCode").asString();
    }

    private void seedLink(String code, String target, Long owner) {
        jdbc.update("INSERT INTO urls (short_code, original_url, created_at, user_id) VALUES (?, ?, now(), ?)",
                code, target, owner);
    }

    private void assertRedirect(String code, String target) throws Exception {
        mvc.perform(get("/" + code)).andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, target))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string(""));
    }

    private String notFoundDetail(long owner, String code) throws Exception {
        String path = URLS + "/" + code;
        var response = problem(mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(owner))),
                404, "URL_NOT_FOUND", path).andReturn();
        JsonNode json = mapper.readTree(response.getResponse().getContentAsString());
        return json.get("detail").asString();
    }

    private static ResultActions problem(ResultActions result, int statusCode, String errorCode, String instance)
            throws Exception {
        return result.andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.errorCode").value(errorCode))
                .andExpect(jsonPath("$.instance").value(instance));
    }
}
