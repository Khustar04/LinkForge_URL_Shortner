package com.linkforge.service;

import java.net.URI;

import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.dto.UrlPageResponse;
import com.linkforge.entity.Url;
import com.linkforge.exception.InvalidPaginationException;
import com.linkforge.exception.InvalidUrlException;
import com.linkforge.exception.ShortCodeGenerationException;
import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.repository.UrlRepository;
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
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UrlService {

    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_INSERT_ATTEMPTS = 5;
    private static final String SHORT_CODE_CONSTRAINT = "urls_short_code_key";
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE_NUMBER = 10_000;

    private final UrlRepository repository;
    private final ShortCodeGenerator shortCodes;
    private final CurrentAccountService accounts;
    private final TransactionTemplate insertTransaction;
    private final String baseUrl;

    public UrlService(UrlRepository repository, ShortCodeGenerator shortCodes,
                      CurrentAccountService accounts, PlatformTransactionManager transactionManager,
                      @Value("${app.base-url}") String baseUrl) {
        this.repository = repository;
        this.shortCodes = shortCodes;
        this.accounts = accounts;
        this.insertTransaction = new TransactionTemplate(transactionManager);
        this.insertTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.baseUrl = normalizeBaseUrl(baseUrl);
    }

    public CreateUrlResponse create(long ownerId, String originalUrl) {
        accounts.requireExisting(ownerId);
        try {
            validateOriginalUrl(originalUrl);
        } catch (IllegalArgumentException exception) {
            throw new InvalidUrlException();
        }

        for (int attempt = 0; attempt < MAX_INSERT_ATTEMPTS; attempt++) {
            String shortCode = shortCodes.generate();
            Url saved;
            try {
                saved = insertTransaction.execute(status ->
                        repository.saveAndFlush(new Url(originalUrl, shortCode, accounts.reference(ownerId))));
            } catch (DataIntegrityViolationException exception) {
                if (!isShortCodeCollision(exception)) {
                    throw exception;
                }
                continue;
            }

            return metadata(saved);
        }

        throw new ShortCodeGenerationException();
    }

    @Transactional(readOnly = true)
    public UrlPageResponse listOwned(long ownerId, String page, String size) {
        accounts.requireExisting(ownerId);
        int pageNumber = pageValue(page, 0, 0, MAX_PAGE_NUMBER);
        int pageSize = pageValue(size, DEFAULT_PAGE_SIZE, 1, MAX_PAGE_SIZE);
        var links = repository.findAllByOwner_IdOrderByCreatedAtDescIdDesc(ownerId,
                PageRequest.of(pageNumber, pageSize));
        return new UrlPageResponse(links.map(this::metadata).getContent(), pageNumber, pageSize,
                links.getTotalElements(), links.getTotalPages());
    }

    @Transactional(readOnly = true)
    public CreateUrlResponse getOwned(long ownerId, String shortCode) {
        accounts.requireExisting(ownerId);
        return repository.findByShortCodeAndOwner_Id(shortCode, ownerId)
                .map(this::metadata).orElseThrow(UrlNotFoundException::new);
    }

    private CreateUrlResponse metadata(Url url) {
        return new CreateUrlResponse(url.getOriginalUrl(), url.getShortCode(),
                baseUrl + "/" + url.getShortCode(), url.getCreatedAt());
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

    public URI resolveOriginalUrl(String shortCode) {
        if (shortCode == null || !shortCode.matches("[0-9A-Za-z]{7}")) {
            throw new UrlNotFoundException();
        }
        Url url = repository.findByShortCode(shortCode).orElseThrow(UrlNotFoundException::new);
        return validateOriginalUrl(url.getOriginalUrl());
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
