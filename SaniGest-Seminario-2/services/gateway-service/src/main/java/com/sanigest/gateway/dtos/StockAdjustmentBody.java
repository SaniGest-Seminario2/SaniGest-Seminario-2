package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Ajuste registrado. {@code changedProducts}: los que tenían otra cantidad, de los {@code countedProducts}. */
public record StockAdjustmentBody(String id, String number, int countedProducts, int changedProducts, Instant createdAt) {}
