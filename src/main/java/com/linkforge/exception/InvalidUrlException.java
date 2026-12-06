package com.linkforge.exception;

public class InvalidUrlException extends RuntimeException {

    public InvalidUrlException() {
        super("Provide an absolute HTTP or HTTPS URL up to 2048 characters without credentials or control characters.");
    }
}
