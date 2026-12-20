package com.linkforge.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

import com.linkforge.dto.RegisterRequest;
import com.linkforge.dto.RegisterResponse;
import com.linkforge.entity.User;
import com.linkforge.exception.RegistrationException;
import com.linkforge.repository.UserRepository;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.linkforge.exception.RegistrationException.Reason.EMAIL_ALREADY_EXISTS;
import static com.linkforge.exception.RegistrationException.Reason.INVALID_EMAIL;
import static com.linkforge.exception.RegistrationException.Reason.INVALID_NAME;
import static com.linkforge.exception.RegistrationException.Reason.INVALID_PASSWORD;

@Service
public class AuthService {

    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_LOCAL_PART_LENGTH = 64;
    private static final int MIN_PASSWORD_CODE_POINTS = 15;
    private static final int MAX_BCRYPT_BYTES = 72;
    private static final String EMAIL_CONSTRAINT = "users_email_key";
    private static final Pattern SURROUNDING_WHITESPACE = Pattern.compile("(?U)^\\s+|\\s+$");
    private static final String EMAIL_ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final Pattern EMAIL_LOCAL = Pattern.compile(EMAIL_ATOM + "(?:\\." + EMAIL_ATOM + ")*");
    private static final String DOMAIN_LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final Pattern EMAIL_DOMAIN = Pattern.compile(DOMAIN_LABEL + "(?:\\." + DOMAIN_LABEL + ")+");

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final TransactionTemplate insertTransaction;

    public AuthService(UserRepository users, PasswordEncoder passwords, PlatformTransactionManager transactions) {
        this.users = users;
        this.passwords = passwords;
        this.insertTransaction = new TransactionTemplate(transactions);
        this.insertTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public RegisterResponse register(RegisterRequest request) {
        String name = normalizeName(request.name());
        String email = normalizeEmail(request.email());
        validatePassword(request.password());

        if (users.existsByEmail(email)) {
            throw new RegistrationException(EMAIL_ALREADY_EXISTS);
        }
        String hash = passwords.encode(request.password());
        User saved;
        try {
            saved = insertTransaction.execute(status -> users.saveAndFlush(new User(name, email, hash)));
        } catch (DataIntegrityViolationException error) {
            if (isDuplicateEmail(error)) {
                throw new RegistrationException(EMAIL_ALREADY_EXISTS);
            }
            throw error;
        }
        return new RegisterResponse(saved.getId(), saved.getName(), saved.getEmail(), saved.getCreatedAt());
    }

    private static String normalizeName(String input) {
        if (input == null || input.codePoints().anyMatch(Character::isISOControl) || hasUnpairedSurrogate(input)) {
            throw new RegistrationException(INVALID_NAME);
        }
        String name = SURROUNDING_WHITESPACE.matcher(input).replaceAll("");
        if (name.isEmpty() || name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new RegistrationException(INVALID_NAME);
        }
        return name;
    }

    static String normalizeEmail(String input) {
        if (input == null || input.codePoints().anyMatch(Character::isISOControl)) {
            throw new RegistrationException(INVALID_EMAIL);
        }
        String email = SURROUNDING_WHITESPACE.matcher(input).replaceAll("");
        int separator = email.indexOf('@');
        if (email.length() > MAX_EMAIL_LENGTH || separator < 1 || separator > MAX_LOCAL_PART_LENGTH
                || !EMAIL_LOCAL.matcher(email.substring(0, separator)).matches()
                || !EMAIL_DOMAIN.matcher(email.substring(separator + 1)).matches()) {
            throw new RegistrationException(INVALID_EMAIL);
        }
        return email.toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (!isBcryptInput(password) || password.codePointCount(0, password.length()) < MIN_PASSWORD_CODE_POINTS) {
            throw new RegistrationException(INVALID_PASSWORD);
        }
    }

    static boolean isBcryptInput(String password) {
        return password != null && !password.isEmpty() && password.length() <= MAX_BCRYPT_BYTES
                && !hasUnpairedSurrogate(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_BCRYPT_BYTES;
    }

    private static boolean hasUnpairedSurrogate(String input) {
        return input.codePoints().anyMatch(codePoint -> codePoint >= Character.MIN_SURROGATE
                && codePoint <= Character.MAX_SURROGATE);
    }

    private static boolean isDuplicateEmail(DataIntegrityViolationException error) {
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && PSQLState.UNIQUE_VIOLATION.getState().equals(postgres.getSQLState())
                    && postgres.getServerErrorMessage() != null
                    && EMAIL_CONSTRAINT.equals(postgres.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }
}
