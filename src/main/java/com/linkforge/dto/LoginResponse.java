package com.linkforge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"accessToken", "tokenType", "expiresIn"})
public record LoginResponse(
        @Schema(description = "Short-lived signed JWT. Keep private.",
                example = "<access-token>")
        String accessToken,
        @Schema(example = "Bearer")
        String tokenType,
        @Schema(description = "Configured validity in seconds.",
                example = "900")
        long expiresIn) {

    @Override
    public String toString() {
        return "LoginResponse[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
