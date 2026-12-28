package com.linkforge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"name", "email", "password"})
public record RegisterRequest(
        @Schema(minLength = 1, maxLength = 100,
                description = "Trimmed Unicode name without controls.",
                example = "Alex Rivera")
        String name,
        @Schema(format = "email", maxLength = 254,
                description = "ASCII email, trimmed and lowercased. Local part up to 64 characters.",
                example = "alex@example.org")
        String email,
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, format = "password", minLength = 15,
                description = "Preserve whitespace. Maximum 72 UTF-8 bytes for BCrypt.",
                example = "Fictional passphrase 42")
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {

    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
