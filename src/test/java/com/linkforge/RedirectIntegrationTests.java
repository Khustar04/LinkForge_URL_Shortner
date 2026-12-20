package com.linkforge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RedirectIntegrationTests {

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String destination = "https://example.com/" + UUID.randomUUID() + "/a%2Fb?q=a%2Bb&lang=en#part";
    private final String email = "redirect-" + UUID.randomUUID() + "@example.test";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private AuthService auth;

    @Autowired
    private AccessTokenService tokens;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @AfterEach
    void removeTestRows() {
        try {
            client.close();
        } finally {
            jdbc.update("DELETE FROM urls WHERE original_url IN (?, ?)", destination, destination + "2");
            jdbc.update("DELETE FROM users WHERE email = ?", email);
        }
    }

    @Test
    void createdLinkRedirectsRepeatedlyWithoutChangingStoredRows() throws Exception {
        assertThat(get("/api/v1/health").statusCode()).isEqualTo(200);
        var post = HttpRequest.newBuilder(uri("/api/v1/urls")).header("Content-Type", "application/json")
                .header("Authorization", ownerAuthorization())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(java.util.Map.of("originalUrl", destination))))
                .build();
        var created = client.send(post, HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);
        String code = mapper.readTree(created.body()).get("shortCode").asString();
        String sql = "SELECT id, original_url, short_code, created_at FROM urls WHERE original_url = ?";
        var before = jdbc.queryForList(sql, destination);
        assertThat(before).hasSize(1);
        assertRedirect(code, destination);
        assertRedirect(code, destination);
        assertThat(jdbc.queryForList(sql, destination)).isEqualTo(before);
    }

    @Test
    void resolvesCaseVariantsIndependently() throws Exception {
        jdbc.update("INSERT INTO urls (original_url, short_code, created_at) VALUES (?, ?, now()), (?, ?, now())",
                destination, "Ph4Case", destination + "2", "ph4Case");
        assertRedirect("Ph4Case", destination);
        assertRedirect("ph4Case", destination + "2");
        assertThat(get("/PH4CASE").statusCode()).isEqualTo(404);
    }

    @Test
    void validationAndMissingLinkLeaveDatabaseUntouched() throws Exception {
        long before = jdbc.queryForObject("SELECT count(*) FROM urls", Long.class);
        var invalid = HttpRequest.newBuilder(uri("/api/v1/urls?token=private-marker"))
                .header("Content-Type", "application/json")
                .header("Authorization", ownerAuthorization())
                .POST(HttpRequest.BodyPublishers.ofString("{\"originalUrl\":\"file:///private-marker\"}")).build();
        var response = client.send(invalid, HttpResponse.BodyHandlers.ofString());
        assertProblem(response, 400, "INVALID_URL", "/api/v1/urls");
        assertProblem(get("/PH5NONE"), 404, "URL_NOT_FOUND", "/PH5NONE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM urls", Long.class)).isEqualTo(before);
    }

    @Test
    void invalidStoredDestinationNeverRedirects() throws Exception {
        String invalid = "file:///private-marker/" + UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO urls (original_url, short_code, created_at) VALUES (?, ?, now())",
                    invalid, "Ph5Bad1");
            assertProblem(get("/Ph5Bad1"), 500, "INTERNAL_ERROR", "/Ph5Bad1");
        } finally {
            jdbc.update("DELETE FROM urls WHERE original_url = ?", invalid);
        }
    }

    private void assertProblem(HttpResponse<String> response, int status, String code, String path) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Location")).isEmpty();
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        var body = mapper.readTree(response.body());
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("errorCode").asString()).isEqualTo(code);
        assertThat(body.get("instance").asString()).isEqualTo(path);
        assertThat(response.body()).doesNotContain("private-marker");
    }

    private void assertRedirect(String code, String expected) throws Exception {
        var response = get("/" + code);
        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).contains(expected);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body()).isEmpty();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private String ownerAuthorization() {
        long id = auth.register(new RegisterRequest("Redirect Fixture", email, "fixture-passphrase-only")).id();
        return "Bearer " + tokens.issue(id).accessToken();
    }
}
