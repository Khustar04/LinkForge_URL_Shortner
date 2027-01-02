package com.linkforge;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.UUID;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.security.AccessTokenService;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.analytics.enabled=false", "app.redirect-cache.enabled=true",
        "app.rate-limit.enabled=true", "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.connect-timeout=100ms", "spring.data.redis.timeout=100ms"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AnalyticsFallbackIT {
    private static ServerSocket unavailable;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) throws IOException {
        PostgresTestDatabase.configure(registry);
        // A reserved loopback socket never answers Redis commands. No shared service is stopped.
        unavailable = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        registry.add("spring.data.redis.port", unavailable::getLocalPort);
    }

    @AfterAll
    static void closeSocket() throws IOException {
        if (unavailable != null) {
            unavailable.close();
        }
    }

    @Test
    void disabledRecorderPreservesOwnerHistoryAndRedirectDuringRedisOutage(
            @Autowired ApplicationContext context, @Autowired MockMvc mvc, @Autowired JdbcTemplate jdbc,
            @Autowired UrlService urls, @Autowired AuthService accounts, @Autowired AccessTokenService tokens)
            throws Exception {
        assertThat(context.containsBean("clickExecutor")).isFalse();
        String fixture = UUID.randomUUID().toString();
        String destination = "https://example.test/" + fixture;
        long owner = accounts.register(new RegisterRequest("Fixture", fixture + "@example.test",
                UUID.randomUUID().toString())).id();
        try {
            String code = urls.create(owner, destination).shortCode();
            jdbc.update("""
                    INSERT INTO click_events(url_id, clicked_at, referrer_domain, browser, operating_system, device_type)
                    SELECT id, now(), 'Unknown', 'Unknown', 'Unknown', 'Unknown' FROM urls WHERE short_code=?
                    """, code);
            String path = "/api/v1/urls/" + code + "/analytics";
            mvc.perform(get("/" + code)).andExpect(status().isFound()).andExpect(header().string("Location", destination));
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", "Bearer " + tokens.issue(owner).accessToken()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalClicks").value(1));
            urls.deleteOwned(owner, code);
            mvc.perform(get("/" + code)).andExpect(status().isGone());
        } finally {
            jdbc.update("DELETE FROM click_events WHERE url_id IN (SELECT id FROM urls WHERE user_id=?)", owner);
            jdbc.update("DELETE FROM urls WHERE user_id=?", owner);
            jdbc.update("DELETE FROM users WHERE id=?", owner);
        }
    }
}
