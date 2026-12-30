package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * The company's receipt ranges. {@code rangeEnd} and {@code expiresOn} are {@code null} without a loaded range or
 * without an expiry; {@code simulatedResult}, if the electronic provider is not the simulated one.
 */
public record FiscalSequencesBody(List<Sequence> sequences, boolean electronicAvailable, String simulatedResult,
        List<Voided> voids) {

    public record Sequence(String series, long next, Long rangeEnd, String expiresOn) {}

    /** Voided numbers; {@code status} is {@code null} in the traditional series, and {@code dgiiType}, in the electronic ones. */
    public record Voided(String id, String series, long from, long to, String reason, String createdBy, Instant createdAt,
            String status, String message, String dgiiType) {}
}
