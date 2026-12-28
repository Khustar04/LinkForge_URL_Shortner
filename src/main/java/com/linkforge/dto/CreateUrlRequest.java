package com.linkforge.dto;

import java.time.format.DateTimeParseException;
import java.time.Instant;
import java.time.OffsetDateTime;

import com.linkforge.exception.UrlLifecycleException.Reason;
import com.linkforge.exception.UrlLifecycleException;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

@Schema(requiredProperties = {"originalUrl"})
public record CreateUrlRequest(
        @Schema(format = "uri", maxLength = 2048,
                description = "Absolute HTTP(S) URL with a host, no credentials or control characters.",
                example = "https://example.org/guide")
        String originalUrl,
        @Schema(types = {"string", "null"}, minLength = 3, maxLength = 16,
                pattern = "^[A-Za-z0-9_-]{3,16}$",
                description = "Omit or send null for a random code. No trimming. Reserved names such as api, swagger and swagger-ui are blocked regardless of case.",
                example = "Guide-42")
        @JsonDeserialize(using = AliasDeserializer.class) String customAlias,
        @Schema(implementation = String.class, types = {"string", "null"}, format = "date-time",
                description = "Future ISO timestamp with offset or Z, within 3650 days. Null or absent means no expiration.",
                example = "2030-06-01T12:00:00Z")
        JsonNode expiresAt) {

    public Instant expiration() {
        if (expiresAt == null || expiresAt.isNull()) {
            return null;
        }
        if (!expiresAt.isString()) {
            throw new UrlLifecycleException(Reason.INVALID_EXPIRATION);
        }
        try {
            return OffsetDateTime.parse(expiresAt.asString()).toInstant();
        } catch (DateTimeParseException ignored) {
            throw new UrlLifecycleException(Reason.INVALID_EXPIRATION);
        }
    }

    static final class AliasDeserializer extends ValueDeserializer<String> {

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "customAlias must be a JSON string or null.");
            }
            return parser.getString();
        }
    }
}
