package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Recorded collection or supplier payment (immutable). {@code createdBy} is the visible name of whoever recorded it.
 * {@code amount} is what lowered the balance; {@code net}, the money that moved: {@code amount} minus what was withheld.
 * If everything was withholding, {@code method} is {@code null}. {@code withholding} (concept, rate and base) is only in
 * the supplier payments that withheld something.
 */
public record PaymentBody(
    String id,
    String number,
    String amount,
    String paymentDate,
    String method,
    String reference,
    String notes,
    String createdBy,
    Instant createdAt,
    String isrWithheld,
    String itbisWithheld,
    String net,
    WithholdingBody withholding
) {}
