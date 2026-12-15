package com.sanigest.gateway.dtos;

import java.util.List;

/** Página de resultados: {@code page} en base 0. */
public record PageBody<T>(List<T> items, int page, int size, long totalElements, int totalPages) {}
