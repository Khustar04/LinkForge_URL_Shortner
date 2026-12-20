package com.linkforge.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import com.linkforge.exception.UrlLifecycleException;
import com.linkforge.exception.UrlLifecycleException.Reason;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public record CreateUrlRequest(String originalUrl,
        @JsonDeserialize(using = AliasDeserializer.class) String customAlias, JsonNode expiresAt) {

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
