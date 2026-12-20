package com.linkforge.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.linkforge.cache.RedirectCache;
import com.linkforge.dto.CreateUrlResponse;
import com.linkforge.entity.LinkStatus;
import com.linkforge.entity.Url;
import com.linkforge.entity.User;
import com.linkforge.exception.AliasException;
import com.linkforge.exception.AuthenticationFailure;
import com.linkforge.exception.InvalidUrlException;
import com.linkforge.exception.ShortCodeGenerationException;
import com.linkforge.exception.UrlLifecycleException;
import com.linkforge.exception.UrlNotFoundException;
import com.linkforge.repository.UrlRepository;
import com.linkforge.util.ShortCodeGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UrlServiceTests {

    private static final long OWNER_ID = 42;
    private final User owner = new User("Owner Fixture", "owner@example.test", "hash-fixture");
    private static final String ORIGINAL_URL = "https://example.com/blog/java%20tips?q=url%2Bjava#links";
    private static final Instant CREATED_AT = Instant.parse("2026-12-05T06:00:00Z");

    @Mock
    private UrlRepository repository;

    @Mock
    private ShortCodeGenerator shortCodes;

    @Mock
    private CurrentAccountService accounts;

    @Mock
    private PlatformTransactionManager transactions;

    private UrlService service;

    @Mock
    private RedirectCache redirectCache;

    @BeforeEach
    void createService() {
        service = new UrlService(repository, shortCodes, accounts, transactions,
                Clock.fixed(CREATED_AT, ZoneOffset.UTC), redirectCache, "https://links.example/prefix/");
    }

    @Test
    void preservesTheDestinationAndBuildsTheShortUrlFromTheConfiguredBase() {
        when(shortCodes.generate()).thenReturn("aB7xK9p");
        stubSuccessfulInsert();

        assertThat(service.create(OWNER_ID, ORIGINAL_URL)).isEqualTo(new CreateUrlResponse(
                ORIGINAL_URL, "aB7xK9p", "https://links.example/prefix/aB7xK9p", CREATED_AT, null, LinkStatus.ACTIVE));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ", "//example.com/page", "https:/example.com", "https://", "https://bad host",
            "https://example.com:99999", "https://example.com:", "https://example.com/%xx",
            "javascript:alert(1)", "data:text/plain,hello", "file:///example",
            "https://user:password@example.com", "https://example.com/path\nnext",
            "https://example.com/?q=%0A", "https://example.com/#%C2%85"
    })
    void rejectsInvalidDestinationsBeforeGeneratingOrPersisting(String originalUrl) {
        assertThatThrownBy(() -> service.create(OWNER_ID, originalUrl))
                .isInstanceOf(InvalidUrlException.class);

        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @Test
    void acceptsTheLengthLimitAndRejectsOneCharacterMore() {
        String prefix = "http://example.com/";
        String longestValidUrl = prefix + "a".repeat(2048 - prefix.length());
        assertThatThrownBy(() -> service.create(OWNER_ID, longestValidUrl + "a"))
                .isInstanceOf(InvalidUrlException.class);
        verifyNoInteractions(shortCodes, repository, transactions);

        when(shortCodes.generate()).thenReturn("aB7xK9p");
        stubSuccessfulInsert();
        assertThat(service.create(OWNER_ID, longestValidUrl).originalUrl()).isEqualTo(longestValidUrl);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "ftp://links.example", "https://user@links.example",
            "https://links.example?query=1", "https://links.example#anchor"})
    void rejectsInvalidBaseUrls(String baseUrl) {
        assertThatThrownBy(() -> new UrlService(repository, shortCodes, accounts, transactions,
                Clock.fixed(CREATED_AT, ZoneOffset.UTC), redirectCache, baseUrl))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.base-url");
    }

    @Test
    void rollsBackTheCollisionBeforeTryingANewCodeInAnIndependentTransaction() {
        var failedTransaction = new SimpleTransactionStatus();
        var successfulTransaction = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(failedTransaction, successfulTransaction);
        when(shortCodes.generate()).thenReturn("aB7xK9p", "zY9xW8v");
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        DataIntegrityViolationException collision = constraintFailure("23505", "urls_short_code_key");
        when(repository.saveAndFlush(any(Url.class)))
                .thenThrow(collision)
                .thenAnswer(invocation -> persisted(invocation.getArgument(0)));

        Instant expiration = CREATED_AT.plusSeconds(60);
        var response = service.create(OWNER_ID, ORIGINAL_URL, null, expiration);
        assertThat(response.shortCode()).isEqualTo("zY9xW8v");
        assertThat(response.expiresAt()).isEqualTo(expiration);

        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        var url = ArgumentCaptor.forClass(Url.class);
        InOrder calls = inOrder(accounts, transactions, repository);
        calls.verify(accounts).requireExisting(OWNER_ID);
        calls.verify(transactions).getTransaction(definition.capture());
        calls.verify(accounts).reference(OWNER_ID);
        calls.verify(repository).saveAndFlush(url.capture());
        calls.verify(transactions).rollback(failedTransaction);
        calls.verify(transactions).getTransaction(definition.capture());
        calls.verify(accounts).reference(OWNER_ID);
        calls.verify(repository).saveAndFlush(url.capture());
        calls.verify(transactions).commit(successfulTransaction);
        assertThat(definition.getAllValues()).allSatisfy(transaction ->
                assertThat(transaction.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        assertThat(url.getAllValues()).extracting(Url::getShortCode).containsExactly("aB7xK9p", "zY9xW8v");
        assertThat(url.getAllValues()).allSatisfy(link ->
                assertThat(ReflectionTestUtils.getField(link, "owner")).isSameAs(owner));
        assertThat(url.getAllValues()).extracting(Url::getExpiresAt).containsExactly(expiration, expiration);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1000, 0, 999, 315360001000000000L})
    void rejectsPastEqualSubMicrosecondAndOutOfRangeExpiration(long offsetNanos) {
        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL, null, CREATED_AT.plusNanos(offsetNanos)))
                .isInstanceOfSatisfying(UrlLifecycleException.class,
                        error -> assertThat(error.getReason()).isEqualTo(UrlLifecycleException.Reason.INVALID_EXPIRATION));
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    @Test
    void rollsBackIfExpirationArrivesWhileInsertIsFlushing() {
        var clock = mock(Clock.class);
        var expiration = CREATED_AT.plusSeconds(1);
        when(clock.instant()).thenReturn(CREATED_AT, CREATED_AT, expiration);
        var shortLived = new UrlService(repository, shortCodes, accounts, transactions, clock, redirectCache, "https://links.example");
        var tx = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(tx);
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        when(repository.saveAndFlush(any(Url.class))).thenAnswer(call -> call.getArgument(0));

        assertThatThrownBy(() -> shortLived.create(OWNER_ID, ORIGINAL_URL, "short-lived", expiration))
                .isInstanceOfSatisfying(UrlLifecycleException.class,
                        error -> assertThat(error.getReason()).isEqualTo(UrlLifecycleException.Reason.INVALID_EXPIRATION));
        verify(transactions).rollback(tx);
        verifyNoInteractions(shortCodes);
    }

    @Test
    void stopsAfterFiveCollisions() {
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(shortCodes.generate()).thenReturn("retry01", "retry02", "retry03", "retry04", "retry05");
        DataIntegrityViolationException collision = constraintFailure("23505", "urls_short_code_key");
        when(repository.saveAndFlush(any(Url.class))).thenThrow(collision);

        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL))
                .isInstanceOf(ShortCodeGenerationException.class)
                .hasMessage("Could not allocate a short code. Please try again.");
        verify(shortCodes, times(5)).generate();
        verify(repository, times(5)).saveAndFlush(any(Url.class));
        verify(transactions, times(5)).rollback(any());
    }

    @ParameterizedTest
    @CsvSource({"23505, urls_pkey", "23502, urls_short_code_key", "23503, urls_user_id_fkey"})
    void doesNotRetryAnUnrelatedConstraintOrSqlState(String state, String constraint) {
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(shortCodes.generate()).thenReturn("aB7xK9p");
        DataIntegrityViolationException failure = constraintFailure(state, constraint);
        when(repository.saveAndFlush(any(Url.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL)).isSameAs(failure);
        verify(shortCodes).generate();
        verify(repository).saveAndFlush(any(Url.class));
    }

    @Test
    void propagatesConnectionFailuresWithoutRetrying() {
        when(shortCodes.generate()).thenReturn("aB7xK9p");
        var failure = new DataAccessResourceFailureException("Database unavailable");
        when(transactions.getTransaction(any())).thenThrow(failure);

        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL)).isSameAs(failure);
        verify(shortCodes).generate();
        verifyNoInteractions(repository);
    }

    @Test
    void resolvesOnlyTheExactCode() {
        String code = "aB7xK9p";
        when(repository.findByShortCode(code)).thenReturn(Optional.of(new Url(ORIGINAL_URL, code)));
        assertThat(service.resolveOriginalUrl(code).toString()).isEqualTo(ORIGINAL_URL);
        assertThatThrownBy(() -> service.resolveOriginalUrl("Ab7xK9p")).isInstanceOf(UrlNotFoundException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ab", "abcdefghijklmnopq", "abc.def", "abc+def", "abc123é"})
    void rejectsMalformedCodesBeforeLookup(String code) {
        assertThatThrownBy(() -> service.resolveOriginalUrl(code)).isInstanceOf(UrlNotFoundException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void propagatesLookupFailures() {
        var failure = new DataAccessResourceFailureException("Unavailable");
        when(repository.findByShortCode("missing")).thenThrow(failure);
        assertThatThrownBy(() -> service.resolveOriginalUrl("missing")).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///invalid", "/relative", "https://example.com/?q=%0D"})
    void refusesInvalidStoredDestinations(String destination) {
        when(repository.findByShortCode("invalid")).thenReturn(Optional.of(new Url(destination, "invalid")));
        assertThatThrownBy(() -> service.resolveOriginalUrl("invalid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void stubSuccessfulInsert() {
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(repository.saveAndFlush(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
    }

    @Test
    void passesExactCustomAliasAndPreservesResponseWithoutDrawingRandomCode() {
        stubSuccessfulInsert();
        var result = service.create(OWNER_ID, ORIGINAL_URL, "My-Link_1");
        assertThat(result.shortCode()).isEqualTo("My-Link_1");
        assertThat(result.shortUrl()).isEqualTo("https://links.example/prefix/My-Link_1");
        assertThat(result.originalUrl()).isEqualTo(ORIGINAL_URL);
        verifyNoInteractions(shortCodes);
    }

    @Test
    void reservedRandomDrawIsSkippedBeforeOpeningAnInsertTransaction() {
        when(shortCodes.generate()).thenReturn("SwAgGeR", "usable1");
        stubSuccessfulInsert();
        assertThat(service.create(OWNER_ID, ORIGINAL_URL, null).shortCode()).isEqualTo("usable1");
        verify(shortCodes, times(2)).generate();
        verify(transactions).getTransaction(any());
    }

    @Test
    void repeatedReservedDrawsFailWithinABoundedBudget() {
        when(shortCodes.generate()).thenReturn("Swagger");
        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL)).isInstanceOf(ShortCodeGenerationException.class);
        verify(shortCodes, times(5)).generate();
        verifyNoInteractions(transactions, repository);
    }

    @ParameterizedTest
    @CsvSource({"23505, urls_short_code_key", "23503, urls_user_id_fkey", "23505, urls_pkey"})
    void customInsertRollsBackWithoutRetryingOrDrawingRandomCode(String state, String constraint) {
        var transaction = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(accounts.reference(OWNER_ID)).thenReturn(owner);
        var failure = constraintFailure(state, constraint);
        when(repository.saveAndFlush(any(Url.class))).thenThrow(failure);

        var thrown = assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL, "Custom-Alias"));
        if ("urls_short_code_key".equals(constraint)) {
            thrown.isInstanceOfSatisfying(AliasException.class,
                    error -> assertThat(error.getReason()).isEqualTo(AliasException.Reason.ALIAS_ALREADY_EXISTS));
        } else {
            thrown.isSameAs(failure);
        }
        verify(transactions).getTransaction(any());
        verify(transactions).rollback(transaction);
        verify(repository).saveAndFlush(any(Url.class));
        verifyNoInteractions(shortCodes);
    }

    @Test
    void rejectsMissingAccountBeforeGeneratingOrWriting() {
        var missing = new AuthenticationFailure(AuthenticationFailure.Reason.INVALID_TOKEN);
        doThrow(missing).when(accounts).requireExisting(OWNER_ID);

        assertThatThrownBy(() -> service.create(OWNER_ID, ORIGINAL_URL)).isSameAs(missing);
        verifyNoInteractions(shortCodes, repository, transactions);
    }

    private static Url persisted(Url url) {
        ReflectionTestUtils.setField(url, "createdAt", CREATED_AT);
        return url;
    }

    private static DataIntegrityViolationException constraintFailure(String state, String constraint) {
        ServerErrorMessage details = mock(ServerErrorMessage.class);
        when(details.getSQLState()).thenReturn(state);
        // A non-unique SQL state is rejected before its constraint name is inspected.
        if ("23505".equals(state)) {
            when(details.getConstraint()).thenReturn(constraint);
        }
        return new DataIntegrityViolationException("Insert failed", new PSQLException(details));
    }
}
