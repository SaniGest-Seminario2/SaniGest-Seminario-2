package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** A received delivery ({@code RCP-000123}). */
public record ReceptionBody(String id, String number, String receptionDate, String notes, List<Line> lines,
        String createdBy, Instant createdAt) {

    public record Line(String productId, String productName, String quantity) {}

    /** Without notes. */
    @Override
    public String toString() {
        return "ReceptionBody[id=" + id + ", number=" + number + "]";
    }
}
