package com.linkforge.exception;

public class AuthenticationFailure extends RuntimeException {

    public enum Reason {
        INVALID_LOGIN_REQUEST,
        INVALID_CREDENTIALS,
        INVALID_TOKEN
    }

    private final Reason reason;

    public AuthenticationFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
