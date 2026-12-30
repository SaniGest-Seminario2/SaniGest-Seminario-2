package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** Received electronic invoice. {@code lines} comes empty in the list. */
public record ReceivedInvoiceBody(
    String id,
    String issuerTaxId,
    String issuerName,
    String ncf,
    String issueDate,
    String paymentCondition,
    String dueDate,
    String subtotal,
    String discount,
    String itbis,
    AddedTaxesBody taxes,
    String total,
    Instant receivedAt,
    String status,
    String reason,
    String respondedBy,
    Instant respondedAt,
    boolean responseSent,
    String supplierId,
    Purchase purchase,
    List<Line> lines
) {

    /** What was recorded with the same supplier and e-NCF. */
    public record Purchase(String id, String number) {}

    public record Line(String description, String quantity, String unitPrice, String discountPercent, String itbisRate,
        String total) {}
}
