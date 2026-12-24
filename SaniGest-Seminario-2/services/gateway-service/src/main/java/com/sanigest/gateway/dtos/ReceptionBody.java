package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** Una entrega recibida ({@code RCP-000123}). */
public record ReceptionBody(String id, String number, String receptionDate, String notes, List<Line> lines,
        String createdBy, Instant createdAt) {

    public record Line(String productId, String productName, String quantity) {}

    /** Sin notas. */
    @Override
    public String toString() {
        return "ReceptionBody[id=" + id + ", number=" + number + "]";
    }
}
