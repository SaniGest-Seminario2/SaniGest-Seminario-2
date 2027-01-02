package com.sanigest.gateway.mappers.invoice;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CreditNote;
import com.sanigest.contract.billing.v1.ElectronicInvoice;
import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.contract.billing.v1.FindListPricesResponse;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceLine;
import com.sanigest.contract.billing.v1.InvoiceListStatus;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceSort;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.contract.billing.v1.InvoiceSummary;
import com.sanigest.contract.billing.v1.IssuerDetails;
import com.sanigest.contract.billing.v1.ListCreditNotesResponse;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.gateway.dtos.common.DocumentRefBody;
import com.sanigest.gateway.dtos.invoice.CreditNoteBody;
import com.sanigest.gateway.dtos.invoice.CustomerPriceBody;
import com.sanigest.gateway.dtos.invoice.ElectronicInvoiceBody;
import com.sanigest.gateway.dtos.invoice.FiscalSequencesBody;
import com.sanigest.gateway.dtos.invoice.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.invoice.InvoiceBody;
import com.sanigest.gateway.dtos.invoice.InvoiceLineBody;
import com.sanigest.gateway.dtos.invoice.InvoiceListItemBody;
import com.sanigest.gateway.dtos.invoice.InvoicePageBody;
import com.sanigest.gateway.dtos.invoice.InvoiceTotalsBody;
import com.sanigest.gateway.dtos.invoice.IssuerDetailsBody;
import com.sanigest.gateway.dtos.sale.SaleTaxesBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of invoices. In REST enums have no prefix ({@code ISSUED}); in the contract, they do
 * ({@code INVOICE_STATUS_ISSUED}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class InvoiceRestMapper {

    public static final String STATUSES = "DRAFT, ISSUED";
    public static final String LIST_STATUSES = "PAID, PENDING, PARTIAL, DRAFT";
    public static final String RECEIPT_TYPES = "CONSUMIDOR_FINAL, CREDITO_FISCAL, REGIMEN_ESPECIAL, GUBERNAMENTAL";
    public static final String PAYMENT_CONDITIONS = "CASH, CREDIT";
    public static final String INCOME_TYPES = "OPERATIONS, FINANCIAL, EXTRAORDINARY, RENTAL, ASSET_SALE, OTHER";
    public static final String SORTS = "-issueDate, issueDate";

    private static final String STATUS = "INVOICE_STATUS_";
    private static final String LIST_STATUS = "INVOICE_LIST_STATUS_";
    private static final String PAYMENT_STATUS = "INVOICE_PAYMENT_STATUS_";
    private static final String RECEIPT_TYPE = "INVOICE_RECEIPT_TYPE_";
    private static final String PAYMENT_CONDITION = "INVOICE_PAYMENT_CONDITION_";
    private static final String INCOME_TYPE = "INCOME_TYPE_";
    private static final String PRODUCT_TYPE = "INVOICE_PRODUCT_TYPE_";

    private InvoiceRestMapper() {}

    public static com.sanigest.gateway.dtos.invoice.InvoiceUsageBody toUsage(com.sanigest.contract.billing.v1.InvoiceUsageResponse response) {
        return new com.sanigest.gateway.dtos.invoice.InvoiceUsageBody(response.getUsed(),
            response.getMax() == 0 ? null : response.getMax());
    }

    public static InvoiceStatus parseStatus(String value) {
        return parse(value, STATUS, InvoiceStatus.class, InvoiceStatus.INVOICE_STATUS_UNSPECIFIED);
    }

    public static InvoiceListStatus parseListStatus(String value) {
        return parse(value, LIST_STATUS, InvoiceListStatus.class, InvoiceListStatus.INVOICE_LIST_STATUS_UNSPECIFIED);
    }

    public static InvoiceReceiptType parseReceiptType(String value) {
        return parse(value, RECEIPT_TYPE, InvoiceReceiptType.class,
            InvoiceReceiptType.INVOICE_RECEIPT_TYPE_UNSPECIFIED);
    }

    public static InvoicePaymentCondition parsePaymentCondition(String value) {
        return parse(value, PAYMENT_CONDITION, InvoicePaymentCondition.class,
            InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED);
    }

    public static IncomeType parseIncomeType(String value) {
        return parse(value, INCOME_TYPE, IncomeType.class, IncomeType.INCOME_TYPE_UNSPECIFIED);
    }

    public static String incomeType(IncomeType value) {
        return domainName(value, INCOME_TYPE);
    }

    public static SaleTaxesBody toTaxes(SaleTaxes saleTaxes) {
        return new SaleTaxesBody(saleTaxes.getSelectiveTax(), saleTaxes.getOtherTaxes(), saleTaxes.getLegalTip());
    }

    /** {@code -issueDate} (most recent first, default) or {@code issueDate}. */
    public static InvoiceSort parseSort(String value) {
        return switch (value) {
            case "-issueDate" -> InvoiceSort.INVOICE_SORT_ISSUE_DATE_DESC;
            case "issueDate" -> InvoiceSort.INVOICE_SORT_ISSUE_DATE_ASC;
            default -> null;
        };
    }

    public static InvoicePageBody toInvoices(ListInvoicesResponse response) {
        var page = response.getPage();
        var invoiceTotals = response.getSummary();
        return new InvoicePageBody(response.getInvoicesList().stream().map(InvoiceRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            response.hasSummary() ? new InvoiceTotalsBody(invoiceTotals.getInvoiced(), invoiceTotals.getCollected(),
                invoiceTotals.getOutstanding(), invoiceTotals.getCount()) : null);
    }

    private static InvoiceListItemBody listItem(InvoiceSummary invoiceSummary) {
        return new InvoiceListItemBody(
            invoiceSummary.getId(),
            invoiceSummary.getNumber(),
            invoiceSummary.getCustomerId(),
            invoiceSummary.getCustomerName(),
            invoiceSummary.getIssueDate(),
            emptyToNull(invoiceSummary.getDueDate()),
            domainName(invoiceSummary.getPaymentCondition(), PAYMENT_CONDITION),
            invoiceSummary.getTotal(),
            invoiceSummary.getBalance(),
            paymentStatus(invoiceSummary.getPaymentStatus()),
            domainName(invoiceSummary.getStatus(), STATUS),
            electronicStatus(invoiceSummary.getElectronicStatus()),
            invoiceSummary.getCredited());
    }

    public static InvoiceBody toDetail(InvoiceResponse response) {
        return new InvoiceBody(
            response.getId(),
            response.getCompanyId(),
            response.getNumber(),
            domainName(response.getStatus(), STATUS),
            domainName(response.getReceiptType(), RECEIPT_TYPE),
            emptyToNull(response.getNcf()),
            response.getCustomerId(),
            response.getCustomerName(),
            emptyToNull(response.getCustomerTaxId()),
            domainName(response.getPaymentCondition(), PAYMENT_CONDITION),
            response.getIssueDate(),
            emptyToNull(response.getDueDate()),
            emptyToNull(response.getNotes()),
            response.getPaymentMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
                : domainName(response.getPaymentMethod(), "PAYMENT_METHOD_"),
            emptyToNull(response.getPaymentAccountId()),
            emptyToNull(response.getPaymentReference()),
            response.getLinesList().stream().map(InvoiceRestMapper::toLine).toList(),
            new InvoiceAmountsBody(response.getSubtotal(), response.getDiscount(), response.getItbis(),
                response.getTotal()),
            response.getBalance(),
            paymentStatus(response.getPaymentStatus()),
            response.getVersion(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null,
            response.hasElectronic() ? toElectronic(response.getElectronic()) : null,
            emptyToNull(response.getIssuerName()),
            emptyToNull(response.getIssuerTaxId()),
            response.getCredited(),
            response.hasIssuer() ? toIssuer(response.getIssuer()) : null,
            emptyToNull(response.getNcfExpiresOn()),
            response.getIsrWithheld(),
            response.getItbisWithheld(),
            toDocumentRef(response.getQuoteId(), response.getQuoteNumber()),
            emptyToNull(response.getRecurringInvoiceId()),
            incomeType(response.getIncomeType()),
            toTaxes(response.getTaxes()),
            emptyToNull(response.getWarehouseId()));
    }

    public static List<CreditNoteBody> creditNotes(ListCreditNotesResponse response) {
        return response.getCreditNotesList().stream().map(InvoiceRestMapper::creditNote).toList();
    }

    public static CreditNoteBody creditNote(CreditNote creditNote) {
        return new CreditNoteBody(creditNote.getId(), creditNote.getNumber(), creditNote.getNcf(),
            creditNote.getInvoiceId(), creditNote.getInvoiceNumber(),
            creditNote.getInvoiceNcf(), creditNote.getCustomerName(), emptyToNull(creditNote.getCustomerTaxId()),
            creditNote.getIssuerName(),
            creditNote.getIssuerTaxId(), creditNote.getIssueDate(), creditNote.getReason(), creditNote.getRestocked(),
            creditNote.getLinesList().stream().map(creditNoteLine -> {
                var invoiceLine = creditNoteLine.getCredited();
                return new CreditNoteBody.Line(creditNoteLine.getLine(), invoiceLine.getProductName(),
                    domainName(invoiceLine.getProductType(), PRODUCT_TYPE),
                    invoiceLine.getQuantity(), invoiceLine.getUnitPrice(), invoiceLine.getDiscountPercent(),
                    invoiceLine.getItbisRate(), invoiceLine.getItbisExempt(),
                    invoiceLine.getSubtotal(), invoiceLine.getDiscount(), invoiceLine.getItbis(),
                    invoiceLine.getTotal(), emptyToNull(invoiceLine.getUnit()),
                    emptyToNull(invoiceLine.getLot()), invoiceLine.getSerialsList());
            }).toList(),
            new InvoiceAmountsBody(creditNote.getSubtotal(), creditNote.getDiscount(), creditNote.getItbis(),
                creditNote.getTotal()), creditNote.getRefunded(),
            creditNote.getRefundMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
                : domainName(creditNote.getRefundMethod(), "PAYMENT_METHOD_"),
            emptyToNull(creditNote.getRefundAccountId()), emptyToNull(creditNote.getRefundReference()),
            creditNote.getCreatedBy(),
            toInstant(creditNote.getCreatedAt()),
            creditNote.hasElectronic() ? toElectronic(creditNote.getElectronic()) : null,
            creditNote.hasIssuer() ? toIssuer(creditNote.getIssuer()) : null, creditNote.getItbisExcluded(),
            toTaxes(creditNote.getTaxes()));
    }

    private static IssuerDetailsBody toIssuer(IssuerDetails issuerDetails) {
        return new IssuerDetailsBody(emptyToNull(issuerDetails.getLegalName()), emptyToNull(issuerDetails.getAddress()),
            emptyToNull(issuerDetails.getMunicipality()), emptyToNull(issuerDetails.getProvince()),
            emptyToNull(issuerDetails.getEmail()));
    }

    private static ElectronicInvoiceBody toElectronic(ElectronicInvoice electronicInvoice) {
        return new ElectronicInvoiceBody(electronicStatus(electronicInvoice.getStatus()),
            emptyToNull(electronicInvoice.getMessage()),
            emptyToNull(electronicInvoice.getSecurityCode()), emptyToNull(electronicInvoice.getQrUrl()),
            electronicInvoice.hasSignedAt() ? toInstant(electronicInvoice.getSignedAt()) : null,
            electronicInvoice.getSimulated());
    }

    private static String electronicStatus(ElectronicInvoiceStatus value) {
        return value == ElectronicInvoiceStatus.ELECTRONIC_INVOICE_STATUS_UNSPECIFIED ? null
            : domainName(value, "ELECTRONIC_INVOICE_STATUS_");
    }

    public static FiscalSequencesBody toSequences(FiscalSequencesResponse response) {
        return new FiscalSequencesBody(response.getSequencesList().stream()
            .map(fiscalSequence -> new FiscalSequencesBody.Sequence(fiscalSequence.getSeries(),
                fiscalSequence.getNext(),
                fiscalSequence.getRangeEnd() == 0 ? null : fiscalSequence.getRangeEnd(),
                emptyToNull(fiscalSequence.getExpiresOn()))).toList(),
            response.getElectronicAvailable(), emptyToNull(response.getSimulatedResult()),
            response.getVoidsList().stream()
            .map(voidedFiscalRange -> new FiscalSequencesBody.Voided(voidedFiscalRange.getId(),
                voidedFiscalRange.getSeries(), voidedFiscalRange.getFrom(), voidedFiscalRange.getTo(),
                voidedFiscalRange.getReason(), voidedFiscalRange.getCreatedBy(),
                toInstant(voidedFiscalRange.getCreatedAt()), electronicStatus(voidedFiscalRange.getStatus()),
                emptyToNull(voidedFiscalRange.getMessage()),
                emptyToNull(voidedFiscalRange.getDgiiType()))).toList());
    }

    public static InvoiceLineBody toLine(InvoiceLine invoiceLine) {
        return new InvoiceLineBody(invoiceLine.getProductId(), invoiceLine.getProductName(),
            domainName(invoiceLine.getProductType(), PRODUCT_TYPE),
            invoiceLine.getQuantity(), invoiceLine.getUnitPrice(), invoiceLine.getDiscountPercent(),
            invoiceLine.getItbisRate(), invoiceLine.getItbisExempt(),
            invoiceLine.getSubtotal(), invoiceLine.getDiscount(), invoiceLine.getItbis(), invoiceLine.getTotal(),
            emptyToNull(invoiceLine.getUnit()), emptyToNull(invoiceLine.getLot()),
            emptyToNull(invoiceLine.getPriceListId()), emptyToNull(invoiceLine.getPriceListName()),
            emptyToNull(invoiceLine.getOriginalPrice()),
            invoiceLine.getSerialsList(), invoiceLine.getUnitFactor());
    }

    public static List<CustomerPriceBody> toCustomerPrices(FindListPricesResponse response) {
        return response.getPricesList().stream().map(price -> new CustomerPriceBody(price.getProductId(), price.getUnitPrice(),
            price.getPriceListId(), price.getPriceListName())).toList();
    }

    /** Drafts have no collection status. */
    private static String paymentStatus(InvoicePaymentStatus value) {
        return value == InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED ? null
            : domainName(value, PAYMENT_STATUS);
    }

    public static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpectedResponse();
        }
        return name.substring(prefix.length());
    }

    public static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    public static DocumentRefBody toDocumentRef(String id, String number) {
        return id.isEmpty() ? null : new DocumentRefBody(id, number);
    }

    public static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }

    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
    }
}
