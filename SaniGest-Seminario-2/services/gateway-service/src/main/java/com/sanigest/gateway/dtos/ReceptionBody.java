package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** A received delivery ({@code RCP-000123}). */
public record ReceptionBody(String id, String number, String receptionDate, @Nullable String notes, List<ReceivedLine> lines,
        String createdBy, Instant createdAt, @Nullable String warehouseId) {

    /** A line for each lot, if the product is controlled by lot; otherwise {@code lot} and {@code expiresOn} are {@code null}. */
    public record ReceivedLine(String productId, String productName, String quantity, @Nullable String lot,
            @Nullable String expiresOn) {}

    /** What a supplier note returned, or can return. */
    public record Line(String productId, String productName, String quantity) {}

    /** Without notes. */
    @Override
    public String toString() {
        return "ReceptionBody[id=" + id + ", number=" + number + "]";
    }
}
