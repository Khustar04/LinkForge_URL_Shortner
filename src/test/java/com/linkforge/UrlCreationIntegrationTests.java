package com.linkforge;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.dto.RegisterRequest;
import com.linkforge.entity.Url;
import com.linkforge.exception.ShortCodeGenerationException;
import com.linkforge.repository.UrlRepository;
import com.linkforge.service.AuthService;
import com.linkforge.service.UrlService;
import com.linkforge.util.ShortCodeGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
class UrlCreationIntegrationTests {

    private final String originalUrl = "https://example.com/integration/" + UUID.randomUUID();
    private final String ownerEmail = "create-" + UUID.randomUUID() + "@example.test";
    private long ownerId;

    @Autowired
    private AuthService auth;

    @Autowired
    private UrlService service;

    @Autowired
    private UrlRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ShortCodeGenerator shortCodes;

    @DynamicPropertySource
    static void configureTestDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @BeforeEach
    void createOwner() {
        ownerId = register(ownerEmail);
    }

    @AfterEach
    void deleteThisTestsCommittedRows() {
        jdbcTemplate.update("DELETE FROM urls WHERE original_url = ?", originalUrl);
        jdbcTemplate.update("DELETE FROM users WHERE email IN (?, ?)", ownerEmail, "other-" + ownerEmail);
    }

    @Test
    void creationCommitsTheReturnedUrlAndTimestamp() {
        Instant beforeInsert = Instant.now().truncatedTo(ChronoUnit.MICROS);
        when(shortCodes.generate()).thenReturn("store01");

        CreateUrlResponse response = service.create(ownerId, originalUrl);

        assertThat(response.createdAt()).isBetween(beforeInsert, Instant.now());
        assertThat(repository.findByShortCode(response.shortCode())).hasValueSatisfying(saved -> {
            assertThat(saved.getId()).isNotNull();
            assertThat(saved.getOriginalUrl()).isEqualTo(response.originalUrl()).isEqualTo(originalUrl);
            assertThat(saved.getShortCode()).isEqualTo(response.shortCode()).isEqualTo("store01");
            assertThat(saved.getCreatedAt()).isEqualTo(response.createdAt());
        });
        assertThat(storedOwner(response.shortCode())).isEqualTo(ownerId);
    }

    @Test
    void creatingTheSameDestinationTwiceCommitsSeparateRows() {
        when(shortCodes.generate()).thenReturn("repeat1", "repeat2");

        CreateUrlResponse first = service.create(ownerId, originalUrl);
        CreateUrlResponse second = service.create(ownerId, originalUrl);

        assertThat(storedCodes()).containsExactlyInAnyOrder(first.shortCode(), second.shortCode());
        assertThat(first.shortCode()).isNotEqualTo(second.shortCode());
    }

    @Test
    void retriesAfterPostgresRejectsADuplicateCode() {
        Url existing = repository.saveAndFlush(new Url(originalUrl, "exists1"));
        when(shortCodes.generate()).thenReturn("exists1", "newCode");

        CreateUrlResponse response = service.create(ownerId, originalUrl);

        assertThat(response.shortCode()).isEqualTo("newCode");
        assertThat(storedCodes()).containsExactlyInAnyOrder("exists1", "newCode");
        assertThat(repository.findByShortCode("exists1").map(Url::getId)).contains(existing.getId());
        assertThat(storedOwner("exists1")).isNull();
        assertThat(storedOwner("newCode")).isEqualTo(ownerId);
        verify(shortCodes, times(2)).generate();
    }

    @Test
    void exhaustingRetriesLeavesOnlyTheExistingRow() {
        Url existing = repository.saveAndFlush(new Url(originalUrl, "taken01"));
        when(shortCodes.generate()).thenReturn("taken01");

        assertThatThrownBy(() -> service.create(ownerId, originalUrl))
                .isInstanceOf(ShortCodeGenerationException.class);

        assertThat(storedCodes()).containsExactly("taken01");
        assertThat(repository.findByShortCode("taken01").map(Url::getId)).contains(existing.getId());
        verify(shortCodes, times(5)).generate();
    }

    @Test
    void concurrentRequestsWithTheSameInitialCodeBothCommitDistinctCodes() throws Exception {
        long otherOwner = register("other-" + ownerEmail);
        CyclicBarrier firstCandidates = new CyclicBarrier(2);
        AtomicInteger calls = new AtomicInteger();
        when(shortCodes.generate()).thenAnswer(invocation -> {
            if (calls.incrementAndGet() <= 2) {
                firstCandidates.await(5, TimeUnit.SECONDS);
                return "racing1";
            }
            return "racing2";
        });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> service.create(ownerId, originalUrl));
            var second = workers.submit(() -> service.create(otherOwner, originalUrl));
            String firstCode = first.get(10, TimeUnit.SECONDS).shortCode();
            String secondCode = second.get(10, TimeUnit.SECONDS).shortCode();
            assertThat(List.of(firstCode, secondCode))
                    .containsExactlyInAnyOrder("racing1", "racing2");
            assertThat(storedCodes()).containsExactlyInAnyOrder("racing1", "racing2");
            assertThat(calls).hasValue(3);
            assertThat(storedOwner(firstCode)).isEqualTo(ownerId);
            assertThat(storedOwner(secondCode)).isEqualTo(otherOwner);
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private List<String> storedCodes() {
        return jdbcTemplate.queryForList("SELECT short_code FROM urls WHERE original_url = ?", String.class, originalUrl);
    }

    private long register(String email) {
        return auth.register(new RegisterRequest("Link Owner Fixture", email, "fixture-passphrase-only")).id();
    }

    private Long storedOwner(String code) {
        return jdbcTemplate.queryForObject("SELECT user_id FROM urls WHERE short_code = ?", Long.class, code);
    }
}
