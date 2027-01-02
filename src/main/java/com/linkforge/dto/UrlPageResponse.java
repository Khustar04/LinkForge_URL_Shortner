package com.linkforge.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"content", "page", "size", "totalElements", "totalPages"})
public record UrlPageResponse(
        List<CreateUrlResponse> content,
        @Schema(minimum = "0", maximum = "10000",
                example = "0")
        int page,
        @Schema(minimum = "1", maximum = "100",
                example = "20")
        int size,
        @Schema(description = "Count of your undeleted links.",
                example = "1")
        long totalElements,
        @Schema(example = "1")
        int totalPages) {
}
