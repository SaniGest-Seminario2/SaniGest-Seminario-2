package com.sanigest.gateway.dtos.common;

import java.util.List;

/** Page of results: {@code page} 0-based. */
public record PageBody<T>(List<T> items, int page, int size, long totalElements, int totalPages) {}
