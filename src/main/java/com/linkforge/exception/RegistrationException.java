package com.linkforge.exception;

public class RegistrationException extends RuntimeException {

    public enum Reason {
        INVALID_NAME("Provide a name of up to 100 characters without control characters."),
        INVALID_EMAIL("Provide a valid email address of up to 254 characters."),
        INVALID_PASSWORD("Provide a password of at least 15 Unicode code points and at most 72 UTF-8 bytes."),
        EMAIL_ALREADY_EXISTS("An account already exists for this email.");

        private final String detail;

        Reason(String detail) {
            this.detail = detail;
        }
    }

    private final Reason reason;

    public RegistrationException(Reason reason) {
        super(reason.detail);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
