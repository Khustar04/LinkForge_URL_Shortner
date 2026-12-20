package com.linkforge.dto;

import java.time.Instant;

import com.linkforge.entity.LinkStatus;

public record CreateUrlResponse(String originalUrl, String shortCode, String shortUrl, Instant createdAt,
        Instant expiresAt, LinkStatus status) {
}
