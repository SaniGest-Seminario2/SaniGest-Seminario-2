package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.PaymentCondition;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** Received electronic invoice. {@code lines} comes empty in the list. */
public record ReceivedInvoiceBody(
    String id,
    String issuerTaxId,
    String issuerName,
    String ncf,
    String issueDate,
    @AllowedValues(of = PaymentCondition.class) String paymentCondition,
    @Nullable String dueDate,
    String subtotal,
    String discount,
    String itbis,
    AddedTaxesBody taxes,
    String total,
    Instant receivedAt,
    @AllowedValues(of = ReceivedInvoiceStatus.class) String status,
    @Nullable String reason,
    @Nullable String respondedBy,
    @Nullable Instant respondedAt,
    boolean responseSent,
    @Nullable String supplierId,
    @Nullable Purchase purchase,
    List<Line> lines
) {

    /** What was recorded with the same supplier and e-NCF. */
    public record Purchase(String id, String number) {}

    public record Line(String description, String quantity, String unitPrice, String discountPercent, String itbisRate,
        String total) {}
}
