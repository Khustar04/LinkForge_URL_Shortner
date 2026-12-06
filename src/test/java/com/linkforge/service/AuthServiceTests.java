package com.linkforge.service;

import java.time.Instant;
import java.util.stream.Stream;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.dto.RegisterResponse;
import com.linkforge.entity.User;
import com.linkforge.exception.RegistrationException;
import com.linkforge.exception.RegistrationException.Reason;
import com.linkforge.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTests {

    private static final String EMAIL = "person@example.test";
    private static final String PASSWORD = "  mock fixture pass  ";
    private static final String ENCODED = "encoder fixture output";
    private static final Instant CREATED = Instant.parse("2026-12-06T07:30:00Z");

    @Mock
    private UserRepository users;

    @Mock
    private PasswordEncoder encoder;

    @Mock
    private PlatformTransactionManager transactions;

    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(users, encoder, transactions);
    }

    @Test
    void normalizesNameAndEmailAndHashesExactPasswordBeforeTheInsertTransaction() {
        String email = "person.name+test@example.test";
        when(encoder.encode(PASSWORD)).thenReturn(ENCODED);
        var transaction = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenAnswer(call -> {
            TransactionDefinition definition = call.getArgument(0);
            assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return transaction;
        });
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> persisted(call.getArgument(0)));

        var response = service.register(new RegisterRequest("  Élodie 林  ", " Person.Name+Test@Example.TEST ", PASSWORD));

        assertThat(response).isEqualTo(new RegisterResponse(9L, "Élodie 林", email, CREATED));
        var order = inOrder(users, encoder, transactions);
        order.verify(users).existsByEmail(email);
        order.verify(encoder).encode(PASSWORD);
        order.verify(transactions).getTransaction(any());
        order.verify(users).saveAndFlush(any(User.class));
        order.verify(transactions).commit(transaction);
    }

    @ParameterizedTest(name = "invalid registration case {index}")
    @MethodSource("invalidRequests")
    void rejectsInvalidRequestsBeforeCheckingOrWritingDatabase(RegisterRequest request, Reason reason) {
        assertReason(request, reason);
        verifyNoInteractions(users, encoder, transactions);
    }

    private static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(new RegisterRequest(null, EMAIL, PASSWORD), Reason.INVALID_NAME),
                Arguments.of(new RegisterRequest("  ", EMAIL, PASSWORD), Reason.INVALID_NAME),
                Arguments.of(new RegisterRequest("bad\u0000name", EMAIL, PASSWORD), Reason.INVALID_NAME),
                Arguments.of(new RegisterRequest("界".repeat(101), EMAIL, PASSWORD), Reason.INVALID_NAME),
                Arguments.of(new RegisterRequest("Name", null, PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "  ", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "not-an-email", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "a..b@example.test", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "a@-example.test", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "p\n@example.test", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "p@éxample.test", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", "a".repeat(64) + "@" + ("b".repeat(63) + ".").repeat(3) + "test", PASSWORD), Reason.INVALID_EMAIL),
                Arguments.of(new RegisterRequest("Name", EMAIL, null), Reason.INVALID_PASSWORD),
                Arguments.of(new RegisterRequest("Name", EMAIL, "a".repeat(14)), Reason.INVALID_PASSWORD),
                Arguments.of(new RegisterRequest("Name", EMAIL, "🙂".repeat(14)), Reason.INVALID_PASSWORD),
                Arguments.of(new RegisterRequest("Name", EMAIL, "a".repeat(73)), Reason.INVALID_PASSWORD),
                Arguments.of(new RegisterRequest("Name", EMAIL, "🙂".repeat(18) + "a"), Reason.INVALID_PASSWORD),
                Arguments.of(new RegisterRequest("Name", EMAIL, "a".repeat(15) + Character.MIN_SURROGATE), Reason.INVALID_PASSWORD));
    }

    @ParameterizedTest(name = "accepted BCrypt byte boundary case {index}")
    @ValueSource(strings = {"a", "🙂"})
    void acceptsExactly72Utf8Bytes(String character) {
        String password = character.repeat(character.length() == 1 ? 72 : 18);
        when(encoder.encode(password)).thenReturn(ENCODED);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> persisted(call.getArgument(0)));

        assertThat(service.register(new RegisterRequest("界".repeat(100), EMAIL, password)).id()).isEqualTo(9L);
    }

    @Test
    void skipsHashingAndInsertionWhenEmailAlreadyExists() {
        when(users.existsByEmail(EMAIL)).thenReturn(true);
        assertReason(new RegisterRequest("Name", "PERSON@example.test", PASSWORD), Reason.EMAIL_ALREADY_EXISTS);
        verifyNoInteractions(encoder, transactions);
    }

    private void assertReason(RegisterRequest request, Reason reason) {
        assertThatThrownBy(() -> service.register(request)).isInstanceOfSatisfying(RegistrationException.class,
                error -> assertThat(error.getReason()).isEqualTo(reason));
    }

    private static User persisted(User user) {
        assertThat(ENCODED.equals(ReflectionTestUtils.getField(user, "passwordHash"))).isTrue();
        ReflectionTestUtils.setField(user, "id", 9L);
        ReflectionTestUtils.setField(user, "createdAt", CREATED);
        return user;
    }
}
