package com.sanigest.catalog.dtos;

/** Indicators for the whole company. {@code lowOrOutOfStock}: stock lower than or equal to the minimum. */
public record ProductSummary(long total, long products, long services, long lowOrOutOfStock) {}
