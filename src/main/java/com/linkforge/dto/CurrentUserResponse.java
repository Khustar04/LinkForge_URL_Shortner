package com.linkforge.dto;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"id", "name", "email", "createdAt"})
public record CurrentUserResponse(
        @Schema(description = "Public account ID.",
                example = "42")
        Long id,
        @Schema(example = "Alex Rivera")
        String name,
        @Schema(format = "email",
                example = "alex@example.org")
        String email,
        @Schema(description = "UTC creation instant.",
                example = "2026-12-01T12:00:00Z")
        Instant createdAt) {
}
