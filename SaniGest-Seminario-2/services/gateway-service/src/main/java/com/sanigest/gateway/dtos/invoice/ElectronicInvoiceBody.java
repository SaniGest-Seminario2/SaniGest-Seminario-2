package com.sanigest.gateway.dtos.invoice;

import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** Status of an electronic invoice with the DGII. {@code simulated}: no fiscal validity (development). */
public record ElectronicInvoiceBody(
    @AllowedValues(of = ElectronicInvoiceStatus.class) String status,
    @Nullable String message,
    @Nullable String securityCode,
    @Nullable String qrUrl,
    @Nullable Instant signedAt,
    boolean simulated
) {}
