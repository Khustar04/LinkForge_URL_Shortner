package com.linkforge;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.linkforge.service.UrlService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.docs.enabled=true", "app.rate-limit.enabled=true", "app.analytics.enabled=true",
        "app.redirect-cache.enabled=true", "spring.data.redis.host=127.0.0.1", "spring.data.redis.database=0",
        "spring.data.redis.timeout=1s", "spring.data.redis.connect-timeout=1s"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class OpenApiIT {
    private static final String LINK = "/api/v1/urls/{shortCode}";
    private static final String REPORT = LINK + "/analytics";
    private static final Set<String> PUBLIC = Set.of("GET /api/v1/health", "GET /{shortCode}",
            "POST /api/v1/auth/register", "POST /api/v1/auth/login");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean UrlService urls;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        RedisRedirectIT.services(registry);
    }

    private JsonNode spec() throws Exception {
        byte[] raw = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(raw);
    }

    @Test
    void completeInventoryAndBearerScope() throws Exception {
        var doc = spec();
        assertThat(doc.at("/info/title").asString()).isEqualTo("LinkForge REST API");
        assertThat(doc.at("/info/version").asString()).isEqualTo("V2");
        assertThat(doc.at("/servers/0/url").asString()).isEqualTo("/");
        assertThat(doc.has("security")).isFalse();
        var scheme = doc.at("/components/securitySchemes/bearerAuth");
        assertThat(scheme.path("type").asString()).isEqualTo("http");
        assertThat(scheme.path("scheme").asString()).isEqualTo("bearer");
        assertThat(scheme.path("bearerFormat").asString()).isEqualTo("JWT");
        var expected = new HashSet<>(PUBLIC);
        expected.addAll(List.of("GET /api/v1/auth/me", "POST /api/v1/urls", "GET /api/v1/urls",
                "GET " + LINK, "DELETE " + LINK, "GET " + REPORT));
        for (String part : List.of("daily", "devices", "browsers", "referrers", "os")) {
            expected.add("GET " + REPORT + "/" + part);
        }
        var actual = new HashSet<String>();
        var ids = new HashSet<String>();
        var paths = doc.path("paths");
        for (String path : paths.propertyNames()) {
            for (String method : paths.path(path).propertyNames()) {
                String key = method.toUpperCase(java.util.Locale.ROOT) + " " + path;
                actual.add(key);
                var op = paths.path(path).path(method);
                assertThat(ids.add(op.path("operationId").asString())).isTrue();
                assertThat(op.path("summary").asString()).isNotBlank();
                assertThat(op.path("description").asString()).isNotBlank();
                assertThat(op.at("/security/0").has("bearerAuth")).as(key).isEqualTo(!PUBLIC.contains(key));
                boolean limited = !path.endsWith("/health") && !path.endsWith("/me");
                assertThat(op.at("/responses/429/headers").has("Retry-After")).as(key).isEqualTo(limited);
                assertThat(op.at("/responses/405/headers").has("Allow")).isTrue();
            }
        }
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void resolvesEverySchemaAndKeepsInternalDataOut() throws Exception {
        var doc = spec();
        checkReferences(doc, doc);
        assertThat(doc.toString()).doesNotContain("passwordHash", "password_hash", "JWT_SECRET", "DB_PASSWORD",
                "user_id", "ownerId", "urlId", "AccountPrincipal", "JwtAuthenticationToken", "HttpServletRequest");
        var schemas = doc.at("/components/schemas");
        assertThat(schemas.at("/RegisterRequest/properties/password/writeOnly").asBoolean()).isTrue();
        assertThat(schemas.at("/RegisterRequest/properties/password/minLength").asInt()).isEqualTo(15);
        assertThat(schemas.at("/LoginRequest/properties/password/writeOnly").asBoolean()).isTrue();
        assertThat(schemas.at("/CreateUrlRequest/required").toString()).isEqualTo("[\"originalUrl\"]");
        assertThat(schemas.at("/CreateUrlRequest/properties/expiresAt/format").asString()).isEqualTo("date-time");
        assertThat(schemas.at("/CreateUrlRequest/properties/customAlias/maxLength").asInt()).isEqualTo(16);
        assertThat(schemas.at("/ProblemDetail/properties").propertyNames()).containsExactlyInAnyOrder(
                "type", "title", "status", "detail", "instance", "errorCode");
        assertThat(schemas.at("/ClickSummary/properties").propertyNames()).containsExactlyInAnyOrder(
                "shortCode", "totalClicks", "todayClicks", "last7DaysClicks", "last30DaysClicks", "lastClickedAt");
        assertThat(schemas.at("/Breakdown/properties/items/maxItems").asInt()).isEqualTo(50);
        assertThat(doc.path("paths").path(REPORT + "/daily").at("/get/parameters").size()).isEqualTo(3);
        assertThat(doc.path("paths").path(REPORT).at("/get/parameters").size()).isOne();
    }

    private void checkReferences(JsonNode doc, JsonNode node) {
        if (node.has("$ref")) {
            String ref = node.path("$ref").asString();
            assertThat(ref).startsWith("#/");
            assertThat(doc.at(ref.substring(1)).isMissingNode()).as(ref).isFalse();
        }
        if (node.isContainer()) {
            node.forEach(child -> checkReferences(doc, child));
        }
    }

    @Test
    void managementAndAccountDtosHaveTheExpectedWireShapes() throws Exception {
        var doc = spec();
        var schemas = doc.at("/components/schemas");
        assertThat(schemas.at("/CreateUrlResponse/properties").propertyNames()).containsExactlyInAnyOrder(
                "originalUrl", "shortCode", "shortUrl", "createdAt", "expiresAt", "status");
        assertThat(schemas.at("/LoginResponse/properties").propertyNames())
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn");
        assertThat(schemas.at("/UrlPageResponse/properties/content/items/$ref").asString())
                .isEqualTo("#/components/schemas/CreateUrlResponse");
        var create = doc.path("paths").path("/api/v1/urls").path("post");
        assertThat(create.at("/requestBody/content/application~1json/examples").size()).isEqualTo(3);
        assertThat(create.at("/responses/201/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/CreateUrlResponse");
    }

    @Test
    void emptyResponsesAndProblemDetails() throws Exception {
        var paths = spec().path("paths");
        var redirect = paths.path("/{shortCode}").at("/get/responses");
        assertThat(redirect.at("/302/headers").propertyNames()).contains("Location", "Cache-Control");
        assertThat(redirect.path("302").has("content")).isFalse();
        assertThat(paths.path(LINK).at("/delete/responses/204").has("content")).isFalse();
        assertThat(redirect.at("/410/content/application~1problem+json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/ProblemDetail");
        assertThat(redirect.at("/410/description").asString()).contains("URL_EXPIRED", "URL_DELETED");
        assertThat(paths.path("/api/v1/urls").at("/post/responses/503/description").asString())
                .contains("RATE_LIMITER_UNAVAILABLE", "SHORT_CODE_GENERATION_FAILED");
    }

    @Test
    void uiAndSpecsDoNotEnterRedirectOrConsumeQuota() throws Exception {
        String hex = UUID.randomUUID().toString().substring(0, 8);
        String peer = "2001:db8::" + hex.substring(0, 4) + ":" + hex.substring(4);
        long before = jdbc.queryForObject("select count(*) from click_events", Long.class);
        for (String path : List.of("/swagger-ui/index.html", "/swagger-ui/swagger-ui.css",
                "/swagger-ui/swagger-ui-bundle.js", "/swagger-ui/swagger-initializer.js",
                "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config")) {
            var response = mvc.perform(get(path).with(r -> { r.setRemoteAddr(peer); return r; }))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(response.getContentAsByteArray()).isNotEmpty();
            if (path.endsWith("yaml")) {
                assertThat(response.getContentAsString()).contains("LinkForge REST API", "bearerAuth", "/analytics/daily");
            }
        }
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isFound())
                .andExpect(redirectedUrl("/swagger-ui/index.html"));
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(jsonPath("$.persistAuthorization").value(false));
        verify(urls, never()).resolveRedirect(anyString());
        assertThat(jdbc.queryForObject("select count(*) from click_events", Long.class)).isEqualTo(before);
        for (String policy : List.of("redirect", "login", "register")) {
            assertThat(redis.hasKey("linkforge:ratelimit:v1:" + policy + ":ip:20010db80000000000000000" + hex)).isFalse();
        }
    }

    @Test
    void protectedApisStillChallengeAndAliasesRetainTheirRoutes() throws Exception {
        for (String path : List.of("/api/v1/auth/me", "/api/v1/urls", "/api/v1/urls/Guide-42",
                "/api/v1/urls/Guide-42/analytics/daily")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
        }
        mvc.perform(post("/api/v1/urls").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/urls/Guide-42")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk());
        String hex = UUID.randomUUID().toString().substring(0, 8);
        String peer = "2001:db8::" + hex.substring(0, 4) + ":" + hex.substring(4);
        try {
            mvc.perform(get("/swagger-ui").with(r -> { r.setRemoteAddr(peer); return r; }))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("URL_NOT_FOUND"));
        } finally {
            redis.delete("linkforge:ratelimit:v1:redirect:ip:20010db80000000000000000" + hex);
        }
        verify(urls).resolveRedirect("swagger-ui");
    }
}
