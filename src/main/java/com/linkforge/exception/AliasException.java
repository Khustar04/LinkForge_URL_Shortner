package com.linkforge.exception;

public class AliasException extends RuntimeException {

    public enum Reason {
        INVALID_ALIAS("Use 3 to 16 ASCII letters, digits, hyphens, or underscores."),
        RESERVED_ALIAS("This alias is reserved."),
        ALIAS_ALREADY_EXISTS("This alias is already in use.");

        private final String detail;

        Reason(String detail) {
            this.detail = detail;
        }
    }

    private final Reason reason;

    public AliasException(Reason reason) {
        super(reason.detail);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
