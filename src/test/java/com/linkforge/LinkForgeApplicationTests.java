package com.linkforge;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.linkforge.entity.Url;
import com.linkforge.repository.UrlRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class LinkForgeApplicationTests {

    @Autowired
    private UrlRepository urlRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @DynamicPropertySource
    static void configureTestDatabase(DynamicPropertyRegistry properties) {
        PostgresTestDatabase.configure(properties);
    }

    @Test
    void contextLoads() {
        // Spring must load the application context before this method runs.
    }

    @Test
    void flywayCreatesUrlsTableAndConnectionsUseUtc() {
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('urls')::text", String.class))
                .isEqualTo("urls");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT success FROM flyway_schema_history WHERE version = '1'
                """, Boolean.class)).isTrue();
        assertThat(jdbcTemplate.queryForObject("SHOW TIME ZONE", String.class)).isEqualTo("UTC");
    }

    @Test
    void persistsAndFindsUrlWithGeneratedIdAndCreationTime() {
        Instant beforeInsert = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Url saved = urlRepository.saveAndFlush(new Url("https://example.com/articles/one", "Article1"));

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isBetween(beforeInsert, Instant.now());

        entityManager.clear();
        assertThat(urlRepository.findByShortCode("Article1")).hasValueSatisfying(found -> {
            assertThat(found.getId()).isEqualTo(saved.getId());
            assertThat(found.getOriginalUrl()).isEqualTo(saved.getOriginalUrl());
            assertThat(found.getShortCode()).isEqualTo("Article1");
            assertThat(found.getCreatedAt()).isEqualTo(saved.getCreatedAt());
        });
    }

    @Test
    void reportsWhetherAShortCodeExists() {
        urlRepository.saveAndFlush(new Url("https://example.com/found", "FoundCode"));

        assertThat(urlRepository.existsByShortCode("FoundCode")).isTrue();
        assertThat(urlRepository.existsByShortCode("MissingCode")).isFalse();
        assertThat(urlRepository.findByShortCode("MissingCode")).isEmpty();
    }

    @Test
    void databaseRejectsDuplicateShortCodes() {
        urlRepository.saveAndFlush(new Url("https://example.com/first", "Duplicate"));

        assertThatThrownBy(() ->
                urlRepository.saveAndFlush(new Url("https://example.com/second", "Duplicate")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(PSQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23505"));
    }

    @Test
    void shortCodesAreCaseSensitive() {
        Url upper = urlRepository.saveAndFlush(new Url("https://example.com/upper", "CaseCode"));
        Url lower = urlRepository.saveAndFlush(new Url("https://example.com/lower", "casecode"));

        assertThat(urlRepository.findByShortCode("CaseCode").map(Url::getId)).contains(upper.getId());
        assertThat(urlRepository.findByShortCode("casecode").map(Url::getId)).contains(lower.getId());
        assertThat(urlRepository.existsByShortCode("CASECODE")).isFalse();
    }
}
