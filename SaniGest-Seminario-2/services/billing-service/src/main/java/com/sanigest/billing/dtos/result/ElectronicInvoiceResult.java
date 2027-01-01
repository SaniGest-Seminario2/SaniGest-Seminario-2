package com.sanigest.billing.dtos.result;

import com.sanigest.billing.enums.status.ElectronicStatus;

import java.time.Instant;

/**
 * Response of the electronic invoicing provider. The seal's data ({@code trackId}, {@code securityCode},
 * {@code qrUrl} and {@code signedAt}) are {@code null} when querying a submission that already had them.
 *
 * @param message reason for the rejection or remark; {@code null} if there is none
 */
public record ElectronicInvoiceResult(ElectronicStatus status, String message, String trackId, String securityCode,
        String qrUrl, Instant signedAt) {}
