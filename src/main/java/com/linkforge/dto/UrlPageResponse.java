package com.linkforge.dto;

import java.util.List;

public record UrlPageResponse(List<CreateUrlResponse> content, int page, int size, long totalElements, int totalPages) {
}
