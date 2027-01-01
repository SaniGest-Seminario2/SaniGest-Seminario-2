package com.sanigest.gateway.mappers.purchase;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus;
import com.sanigest.contract.purchasing.v1.SimulatedInvoiceKind;
import com.sanigest.gateway.dtos.purchase.ReceivedInvoiceBody;
import com.sanigest.gateway.dtos.purchase.ReceivedInvoicePageBody;

import io.grpc.Status;

import java.time.Instant;

/** REST ↔ gRPC translation of received invoices. In REST enums have no prefix. */
public final class ReceivedInvoiceRestMapper {

    public static final String STATUSES = "PENDING, APPROVED, REJECTED";
    public static final String DECISIONS = "APPROVED, REJECTED";
    public static final String SIMULATED_KINDS = "SUPPLIES, RESTAURANT, TELECOM";
    private static final String STATUS = "RECEIVED_INVOICE_STATUS_";
    private static final String CONDITION = "PAYMENT_CONDITION_";

    private ReceivedInvoiceRestMapper() {}

    public static ReceivedInvoiceStatus parseStatus(String value) {
        return switch (value) {
            case "PENDING" -> ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_PENDING;
            case "APPROVED" -> ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_APPROVED;
            case "REJECTED" -> ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_REJECTED;
            default -> null;
        };
    }

    public static ReceivedInvoiceStatus parseDecision(String value) {
        return "PENDING".equals(value) ? null : parseStatus(value);
    }

    public static SimulatedInvoiceKind parseSimulatedKind(String value) {
        return switch (value) {
            case "SUPPLIES" -> SimulatedInvoiceKind.SIMULATED_INVOICE_KIND_SUPPLIES;
            case "RESTAURANT" -> SimulatedInvoiceKind.SIMULATED_INVOICE_KIND_RESTAURANT;
            case "TELECOM" -> SimulatedInvoiceKind.SIMULATED_INVOICE_KIND_TELECOM;
            default -> null;
        };
    }

    public static ReceivedInvoicePageBody toPage(ListReceivedInvoicesResponse response) {
        var page = response.getPage();
        return new ReceivedInvoicePageBody(response.getInvoicesList().stream().map(ReceivedInvoiceRestMapper::toInvoice)
            .toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(), response.getAvailable(),
            response.getSimulated());
    }

    public static ReceivedInvoiceBody toInvoice(ReceivedInvoiceResponse response) {
        return new ReceivedInvoiceBody(response.getId(), response.getIssuerTaxId(), response.getIssuerName(),
            response.getNcf(), response.getIssueDate(),
            domainName(response.getPaymentCondition(), CONDITION), emptyToNull(response.getDueDate()),
            response.getSubtotal(), response.getDiscount(),
            response.getItbis(), PurchaseRestMapper.toTaxes(response.getTaxes()), response.getTotal(),
            toInstant(response.getReceivedAt()), domainName(response.getStatus(), STATUS),
            emptyToNull(response.getReason()), emptyToNull(response.getRespondedBy()),
            response.hasRespondedAt() ? toInstant(response.getRespondedAt()) : null, response.getResponseSent(),
            emptyToNull(response.getSupplierId()),
            response.getPurchaseId().isEmpty() ? null
                : new ReceivedInvoiceBody.Purchase(response.getPurchaseId(), response.getPurchaseNumber()),
            response.getLinesList().stream()
            .map(receivedInvoiceLine -> new ReceivedInvoiceBody.Line(receivedInvoiceLine.getDescription(),
                receivedInvoiceLine.getQuantity(),
                receivedInvoiceLine.getUnitPrice(), receivedInvoiceLine.getDiscountPercent(),
                receivedInvoiceLine.getItbisRate(), receivedInvoiceLine.getTotal())).toList());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }
}
