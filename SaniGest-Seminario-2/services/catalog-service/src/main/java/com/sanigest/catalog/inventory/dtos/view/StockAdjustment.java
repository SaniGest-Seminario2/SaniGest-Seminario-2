package com.sanigest.catalog.inventory.dtos.view;

import java.time.Instant;
import java.util.UUID;

/** Recorded adjustment. {@code changed}: products whose stock changed, out of the {@code counted} ones. */
public record StockAdjustment(UUID id, String number, int counted, int changed, Instant createdAt) {}
