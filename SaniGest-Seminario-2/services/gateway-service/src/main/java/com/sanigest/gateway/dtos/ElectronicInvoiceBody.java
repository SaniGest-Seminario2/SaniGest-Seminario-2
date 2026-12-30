package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Status of an electronic invoice with the DGII. {@code simulated}: no fiscal validity (development). */
public record ElectronicInvoiceBody(String status, String message, String securityCode, String qrUrl, Instant signedAt,
    boolean simulated) {}
