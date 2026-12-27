package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus;
import com.sanigest.contract.purchasing.v1.SimulatedInvoiceKind;
import com.sanigest.gateway.dtos.ReceivedInvoiceBody;
import com.sanigest.gateway.dtos.ReceivedInvoicePageBody;

import io.grpc.Status;

import java.time.Instant;

/** Traducción REST ↔ gRPC de facturas recibidas. En REST los enums van sin prefijo. */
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

    public static ReceivedInvoicePageBody page(ListReceivedInvoicesResponse r) {
        var page = r.getPage();
        return new ReceivedInvoicePageBody(r.getInvoicesList().stream().map(ReceivedInvoiceRestMapper::invoice).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(), r.getAvailable(), r.getSimulated());
    }

    public static ReceivedInvoiceBody invoice(ReceivedInvoiceResponse r) {
        return new ReceivedInvoiceBody(r.getId(), r.getIssuerTaxId(), r.getIssuerName(), r.getNcf(), r.getIssueDate(),
            domainName(r.getPaymentCondition(), CONDITION), emptyToNull(r.getDueDate()), r.getSubtotal(), r.getDiscount(),
            r.getItbis(), PurchaseRestMapper.taxes(r.getTaxes()), r.getTotal(), instant(r.getReceivedAt()), domainName(r.getStatus(), STATUS),
            emptyToNull(r.getReason()), emptyToNull(r.getRespondedBy()),
            r.hasRespondedAt() ? instant(r.getRespondedAt()) : null, r.getResponseSent(), emptyToNull(r.getSupplierId()),
            r.getPurchaseId().isEmpty() ? null
                : new ReceivedInvoiceBody.Purchase(r.getPurchaseId(), r.getPurchaseNumber()),
            r.getLinesList().stream().map(l -> new ReceivedInvoiceBody.Line(l.getDescription(), l.getQuantity(),
                l.getUnitPrice(), l.getDiscountPercent(), l.getItbisRate(), l.getTotal())).toList());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Purchasing Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }
}
