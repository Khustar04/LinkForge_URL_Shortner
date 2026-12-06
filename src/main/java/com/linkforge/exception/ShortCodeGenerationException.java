package com.linkforge.exception;

public class ShortCodeGenerationException extends RuntimeException {

    public ShortCodeGenerationException() {
        super("Could not allocate a short code. Please try again.");
    }
}
