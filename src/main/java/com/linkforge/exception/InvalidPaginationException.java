package com.linkforge.exception;

public class InvalidPaginationException extends RuntimeException {

    public InvalidPaginationException() {
        super("Provide a page from 0 to 10000 and a size from 1 to 100.");
    }
}
