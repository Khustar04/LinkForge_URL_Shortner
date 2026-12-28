package com.linkforge.dto;

import java.time.Instant;

import com.linkforge.entity.LinkStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"originalUrl", "shortCode", "shortUrl", "createdAt", "expiresAt", "status"})
public record CreateUrlResponse(
        @Schema(format = "uri",
                example = "https://example.org/guide")
        String originalUrl,
        @Schema(pattern = "^[A-Za-z0-9_-]{3,16}$",
                example = "Guide-42")
        String shortCode,
        @Schema(format = "uri",
                example = "https://links.example.org/Guide-42")
        String shortUrl,
        @Schema(description = "UTC creation instant.",
                example = "2026-12-01T12:00:00Z")
        Instant createdAt,
        @Schema(types = {"string", "null"}, format = "date-time",
                description = "UTC expiration, null for permanent links.")
        Instant expiresAt,
        @Schema(description = "Derived status. Deleted records are hidden from private reads.",
                example = "ACTIVE")
        LinkStatus status) {
}
