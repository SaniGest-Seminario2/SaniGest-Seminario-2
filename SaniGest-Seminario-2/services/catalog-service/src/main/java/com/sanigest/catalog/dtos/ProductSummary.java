package com.sanigest.catalog.dtos;

/** Indicadores de toda la empresa. {@code lowOrOutOfStock}: existencias menores o iguales que el mínimo. */
public record ProductSummary(long total, long products, long services, long lowOrOutOfStock) {}
