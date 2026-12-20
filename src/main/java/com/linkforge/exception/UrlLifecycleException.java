package com.linkforge.exception;

public class UrlLifecycleException extends RuntimeException {

    public enum Reason {
        INVALID_EXPIRATION("Provide a future ISO-8601 timestamp with an explicit offset, at most 3650 days ahead."),
        URL_EXPIRED("This short link has expired."),
        URL_DELETED("This short link has been deleted.");

        private final String detail;

        Reason(String detail) {
            this.detail = detail;
        }
    }

    private final Reason reason;

    public UrlLifecycleException(Reason reason) {
        super(reason.detail);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
