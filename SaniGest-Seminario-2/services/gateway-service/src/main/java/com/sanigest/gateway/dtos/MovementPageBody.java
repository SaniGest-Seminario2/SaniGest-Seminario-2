package com.sanigest.gateway.dtos;

import java.util.List;

/** Página de ingresos y egresos con el resumen de todo el filtro. */
public record MovementPageBody(List<MovementBody> items, int page, int size, long totalElements, int totalPages,
        MovementSummaryBody summary) {}
