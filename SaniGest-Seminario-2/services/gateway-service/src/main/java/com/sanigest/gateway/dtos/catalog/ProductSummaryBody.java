package com.sanigest.gateway.dtos.catalog;

/** Indicators for the whole company. {@code lowOrOutOfStock} includes the items that are at the minimum. */
public record ProductSummaryBody(long total, long products, long services, long lowOrOutOfStock) {}
