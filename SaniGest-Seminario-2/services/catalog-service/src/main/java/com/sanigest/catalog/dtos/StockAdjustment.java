package com.sanigest.catalog.dtos;

import java.time.Instant;
import java.util.UUID;

/** Ajuste registrado. {@code changed}: productos cuyas existencias cambiaron, de los {@code counted}. */
public record StockAdjustment(UUID id, String number, int counted, int changed, Instant createdAt) {}
