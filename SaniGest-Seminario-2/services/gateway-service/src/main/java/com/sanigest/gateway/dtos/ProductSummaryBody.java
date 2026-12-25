package com.sanigest.gateway.dtos;

/** Indicadores de toda la empresa. {@code lowOrOutOfStock} incluye los artículos que están en el mínimo. */
public record ProductSummaryBody(long total, long products, long services, long lowOrOutOfStock) {}
