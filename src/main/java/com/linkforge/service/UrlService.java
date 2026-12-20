package com.linkforge.service;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.linkforge.cache.RedirectCache;
import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.dto.UrlPageResponse;
import com.linkforge.entity.LinkStatus;
import com.linkforge.entity.Url;
import com.linkforge.exception.AliasException;
import com.linkforge.exception.InvalidPaginationException;
import com.linkforge.exception.InvalidUrlException;
import com.linkforge.exception.ShortCodeGenerationException;
import com.linkforge.exception.UrlLifecycleException;
import com.linkforge.exception.UrlLifecycleException.Reason;
import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.repository.UrlRepository;
import com.linkforge.util.AliasPolicy;
import com.linkforge.util.ShortCodeGenerator;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class UrlService {

    private static final Logger LOG = LoggerFactory.getLogger(UrlService.class);
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_INSERT_ATTEMPTS = 5;
    private static final int MAX_RANDOM_DRAWS_PER_ATTEMPT = 5;
    private static final String SHORT_CODE_CONSTRAINT = "urls_short_code_key";
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE_NUMBER = 10_000;
    private static final Duration MAX_EXPIRATION = Duration.ofDays(3650);

    private final UrlRepository repository;
    private final ShortCodeGenerator shortCodes;
    private final CurrentAccountService accounts;
    private final TransactionTemplate insertTransaction;
    private final TransactionTemplate deleteTransaction;
    private final RedirectCache redirectCache;
    private final Clock clock;
    private final String baseUrl;

    public UrlService(UrlRepository repository, ShortCodeGenerator shortCodes,
                      CurrentAccountService accounts, PlatformTransactionManager transactionManager, Clock clock,
                      RedirectCache redirectCache, @Value("${app.base-url}") String baseUrl) {
        this.repository = repository;
        this.shortCodes = shortCodes;
        this.accounts = accounts;
        this.clock = clock;
        this.redirectCache = redirectCache;
        this.deleteTransaction = new TransactionTemplate(transactionManager);
        this.insertTransaction = new TransactionTemplate(transactionManager);
        this.insertTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.baseUrl = normalizeBaseUrl(baseUrl);
    }

    public CreateUrlResponse create(long ownerId, String originalUrl) {
        return create(ownerId, originalUrl, null);
    }

    public CreateUrlResponse create(long ownerId, String originalUrl, String customAlias) {
        return create(ownerId, originalUrl, customAlias, null);
    }

    public CreateUrlResponse create(long ownerId, String originalUrl, String customAlias, Instant expiration) {
        accounts.requireExisting(ownerId);
        try {
            validateOriginalUrl(originalUrl);
        } catch (IllegalArgumentException exception) {
            throw new InvalidUrlException();
        }

        Instant expiresAt = expiration == null ? null : expiration.truncatedTo(ChronoUnit.MICROS);
        if (customAlias != null) {
            AliasPolicy.validateRequested(customAlias);
        }
        validateExpiration(expiresAt, clock.instant());

        if (customAlias != null) {
            try {
                return insert(ownerId, originalUrl, customAlias, expiresAt);
            } catch (DataIntegrityViolationException exception) {
                if (isShortCodeCollision(exception)) {
                    throw new AliasException(AliasException.Reason.ALIAS_ALREADY_EXISTS);
                }
                throw exception;
            }
        }

        for (int attempt = 0; attempt < MAX_INSERT_ATTEMPTS; attempt++) {
            String shortCode = nextRandomCode();
            try {
                return insert(ownerId, originalUrl, shortCode, expiresAt);
            } catch (DataIntegrityViolationException exception) {
                if (!isShortCodeCollision(exception)) {
                    throw exception;
                }
            }
        }

        throw new ShortCodeGenerationException();
    }

    private CreateUrlResponse insert(long ownerId, String originalUrl, String shortCode, Instant expiresAt) {
        return insertTransaction.execute(status -> {
            var owner = accounts.reference(ownerId);
            Instant now = clock.instant();
            validateExpiration(expiresAt, now);
            Url saved = repository.saveAndFlush(new Url(originalUrl, shortCode, owner,
                    now.truncatedTo(ChronoUnit.MICROS), expiresAt));
            Instant responseTime = expiresAt == null ? now : clock.instant();
            validateExpiration(expiresAt, responseTime);
            return metadata(saved, responseTime);
        });
    }

    private static void validateExpiration(Instant expiresAt, Instant now) {
        if (expiresAt != null && (!expiresAt.isAfter(now) || expiresAt.isAfter(now.plus(MAX_EXPIRATION)))) {
            throw new UrlLifecycleException(Reason.INVALID_EXPIRATION);
        }
    }

    private String nextRandomCode() {
        for (int draw = 0; draw < MAX_RANDOM_DRAWS_PER_ATTEMPT; draw++) {
            String candidate = shortCodes.generate();
            if (!AliasPolicy.isReserved(candidate)) {
                return candidate;
            }
        }
        throw new ShortCodeGenerationException();
    }

    @Transactional(readOnly = true)
    public UrlPageResponse listOwned(long ownerId, String page, String size) {
        accounts.requireExisting(ownerId);
        int pageNumber = pageValue(page, 0, 0, MAX_PAGE_NUMBER);
        int pageSize = pageValue(size, DEFAULT_PAGE_SIZE, 1, MAX_PAGE_SIZE);
        var links = repository.findAllByOwner_IdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(ownerId,
                PageRequest.of(pageNumber, pageSize));
        Instant now = clock.instant();
        return new UrlPageResponse(links.map(url -> metadata(url, now)).getContent(), pageNumber, pageSize,
                links.getTotalElements(), links.getTotalPages());
    }

    @Transactional(readOnly = true)
    public CreateUrlResponse getOwned(long ownerId, String shortCode) {
        accounts.requireExisting(ownerId);
        requireLookupFormat(shortCode);
        Url link = repository.findByShortCodeAndOwner_IdAndDeletedAtIsNull(shortCode, ownerId)
                .orElseThrow(UrlNotFoundException::new);
        return metadata(link, clock.instant());
    }

    public void deleteOwned(long ownerId, String shortCode) {
        if (!redirectCache.usable()) {
            deleteTransaction.executeWithoutResult(status -> markDeleted(ownerId, shortCode));
            return;
        }
        requireLookupFormat(shortCode);
        var lock = redirectCache.stripe(shortCode);
        lock.lock();
        try {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                // Keep the stripe through an enclosing transaction's commit or rollback.
                deleteTransaction.executeWithoutResult(status -> markDeleted(ownerId, shortCode));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        redirectCache.invalidate(shortCode);
                    }

                    @Override
                    public void afterCompletion(int status) {
                        lock.unlock();
                    }

                });
                lock.lock();
                return;
            }
            deleteTransaction.executeWithoutResult(status -> markDeleted(ownerId, shortCode));
            redirectCache.invalidate(shortCode);
        } finally {
            lock.unlock();
        }
    }

    private void markDeleted(long ownerId, String shortCode) {
        accounts.requireExisting(ownerId);
        requireLookupFormat(shortCode);
        Instant deletedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (repository.markDeleted(shortCode, ownerId, deletedAt) == 0
                && !repository.existsByShortCodeAndOwner_Id(shortCode, ownerId)) {
            throw new UrlNotFoundException();
        }
    }

    private CreateUrlResponse metadata(Url url, Instant now) {
        return new CreateUrlResponse(url.getOriginalUrl(), url.getShortCode(),
                baseUrl + "/" + url.getShortCode(), url.getCreatedAt(), url.getExpiresAt(), url.statusAt(now));
    }

    private static int pageValue(String input, int defaultValue, int minimum, int maximum) {
        if (input == null) {
            return defaultValue;
        }
        if (!input.matches("[0-9]+")) {
            throw new InvalidPaginationException();
        }
        try {
            int value = Integer.parseInt(input);
            if (value >= minimum && value <= maximum) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Oversized decimal input is also an invalid page request.
        }
        throw new InvalidPaginationException();
    }

    public record ResolvedRedirect(Long urlId, URI destination, Instant resolvedAt) {}

    public URI resolveOriginalUrl(String shortCode) {
        return resolveRedirect(shortCode).destination();
    }

    public ResolvedRedirect resolveRedirect(String shortCode) {
        requireLookupFormat(shortCode);
        if (!redirectCache.usable() || TransactionSynchronizationManager.isActualTransactionActive()) {
            LOG.debug("Redirect cache bypass");
            return resolveFromDatabase(shortCode, false);
        }
        var lock = redirectCache.stripe(shortCode);
        lock.lock();
        try {
            var cached = redirectCache.lookup(shortCode);
            if (cached != null && cached.activeAt(clock.instant())) {
                try {
                    URI destination = validateOriginalUrl(cached.originalUrl());
                    if (redirectCache.usable() && cached.activeAt(clock.instant())) {
                        LOG.debug("Redirect cache hit");
                        return new ResolvedRedirect(cached.urlId(), destination, clock.instant());
                    }
                } catch (IllegalArgumentException e) {
                    LOG.debug("Redirect cache invalid destination");
                }
            }
            return resolveFromDatabase(shortCode, true);
        } finally {
            lock.unlock();
        }
    }

    private ResolvedRedirect resolveFromDatabase(String shortCode, boolean populateCache) {
        LOG.debug("Redirect PostgreSQL lookup");
        Url url = repository.findByShortCode(shortCode).orElseThrow(UrlNotFoundException::new);
        LinkStatus status = url.statusAt(clock.instant());
        if (status == LinkStatus.DELETED) {
            throw new UrlLifecycleException(Reason.URL_DELETED);
        }
        if (status == LinkStatus.EXPIRED) {
            throw new UrlLifecycleException(Reason.URL_EXPIRED);
        }
        URI destination = validateOriginalUrl(url.getOriginalUrl());
        if (populateCache) {
            redirectCache.store(shortCode, new RedirectCache.Entry(url.getId(), url.getOriginalUrl(), url.getExpiresAt()));
        }
        return new ResolvedRedirect(url.getId(), destination, clock.instant());
    }

    private static void requireLookupFormat(String code) {
        if (!AliasPolicy.matchesFormat(code)) {
            throw new UrlNotFoundException();
        }
    }

    private static URI validateOriginalUrl(String originalUrl) {
        if (originalUrl == null || originalUrl.isBlank() || originalUrl.length() > MAX_URL_LENGTH) {
            throw new IllegalArgumentException("URL is missing or has an invalid length.");
        }
        return parseHttpUrl(originalUrl);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        try {
            URI uri = parseHttpUrl(baseUrl);
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("Base URL includes a query or fragment.");
            }
            return baseUrl.replaceFirst("/+$", "");
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "app.base-url must be an absolute HTTP or HTTPS URL without credentials, a query, or a fragment.");
        }
    }

    private static URI parseHttpUrl(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || containsControlCharacters(uri.getPath())
                || containsControlCharacters(uri.getQuery())
                || containsControlCharacters(uri.getFragment())) {
            throw new IllegalArgumentException("Invalid HTTP or HTTPS URL.");
        }
        return uri;
    }

    private static boolean containsControlCharacters(String value) {
        return value != null && value.chars().anyMatch(Character::isISOControl);
    }

    private static boolean isShortCodeCollision(DataIntegrityViolationException exception) {
        for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && PSQLState.UNIQUE_VIOLATION.getState().equals(postgres.getSQLState())
                    && postgres.getServerErrorMessage() != null
                    && SHORT_CODE_CONSTRAINT.equals(postgres.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }
}
