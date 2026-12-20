package com.linkforge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RegisterRequest(
        String name,
        String email,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {

    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
