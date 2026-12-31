package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** A received delivery ({@code RCP-000123}). */
public record ReceptionBody(String id, String number, String receptionDate, @Nullable String notes, List<Line> lines,
        String createdBy, Instant createdAt, @Nullable String warehouseId) {

    public record Line(String productId, String productName, String quantity) {}

    /** Without notes. */
    @Override
    public String toString() {
        return "ReceptionBody[id=" + id + ", number=" + number + "]";
    }
}
