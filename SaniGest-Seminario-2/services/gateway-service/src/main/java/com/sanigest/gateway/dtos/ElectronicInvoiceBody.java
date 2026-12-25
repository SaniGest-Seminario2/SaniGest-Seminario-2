package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Estado de una factura electrónica ante la DGII. {@code simulated}: sin validez fiscal (desarrollo). */
public record ElectronicInvoiceBody(String status, String message, String securityCode, String qrUrl, Instant signedAt,
    boolean simulated) {}
