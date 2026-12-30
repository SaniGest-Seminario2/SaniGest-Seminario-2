package com.sanigest.gateway.dtos;

import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The company's receipt ranges. {@code rangeEnd} and {@code expiresOn} are {@code null} without a loaded range or
 * without an expiry; {@code simulatedResult}, if the electronic provider is not the simulated one.
 */
public record FiscalSequencesBody(
    List<Sequence> sequences,
    boolean electronicAvailable,
    @Values({
        "ACCEPTED", "ACCEPTED_CONDITIONAL", "REJECTED", "IN_PROCESS", "UNAVAILABLE"}) @Nullable String simulatedResult,
    List<Voided> voids
) {

    public record Sequence(
        @Values({"B01", "B02", "B04", "B14", "B15", "E31", "E32", "E34", "E44", "E45"}) String series,
        long next,
        @Nullable Long rangeEnd,
        @Nullable String expiresOn
    ) {}

    /** Voided numbers; {@code status} is {@code null} in the traditional series, and {@code dgiiType}, in the electronic ones. */
    public record Voided(
        String id,
        @Values({"B01", "B02", "B04", "B14", "B15", "E31", "E32", "E34", "E44", "E45"}) String series,
        long from,
        long to,
        String reason,
        String createdBy,
        Instant createdAt,
        @Values(of = ElectronicInvoiceStatus.class) @Nullable String status,
        @Nullable String message,
        @Values({"01", "02", "03", "08", "09", "10"}) @Nullable String dgiiType
    ) {}
}
