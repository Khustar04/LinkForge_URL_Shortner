package com.linkforge.exception;

public class UrlNotFoundException extends RuntimeException {

    public UrlNotFoundException() {
        super("No URL exists for this short code.");
    }
}
