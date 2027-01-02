package com.linkforge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"email", "password"})
public record LoginRequest(
        @Schema(format = "email", maxLength = 254,
                description = "ASCII email, trimmed and lowercased. Local part up to 64 characters.",
                example = "alex@example.org")
        String email,
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, format = "password", minLength = 1,
                description = "Preserve whitespace. Maximum 72 UTF-8 bytes for BCrypt.",
                example = "Fictional passphrase 42")
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {

    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
