package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CreditNote;
import com.sanigest.contract.billing.v1.ElectronicInvoice;
import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceLine;
import com.sanigest.contract.billing.v1.IssuerDetails;
import com.sanigest.contract.billing.v1.InvoiceListStatus;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceSort;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.contract.billing.v1.InvoiceSummary;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ListCreditNotesResponse;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.gateway.dtos.CreditNoteBody;
import com.sanigest.gateway.dtos.DocumentRefBody;
import com.sanigest.gateway.dtos.ElectronicInvoiceBody;
import com.sanigest.gateway.dtos.FiscalSequencesBody;
import com.sanigest.gateway.dtos.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.InvoiceBody;
import com.sanigest.gateway.dtos.InvoiceLineBody;
import com.sanigest.gateway.dtos.IssuerDetailsBody;
import com.sanigest.gateway.dtos.InvoiceListItemBody;
import com.sanigest.gateway.dtos.InvoicePageBody;
import com.sanigest.gateway.dtos.InvoiceTotalsBody;
import com.sanigest.gateway.dtos.SaleTaxesBody;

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

    public static com.sanigest.gateway.dtos.InvoiceUsageBody usage(com.sanigest.contract.billing.v1.InvoiceUsageResponse u) {
        return new com.sanigest.gateway.dtos.InvoiceUsageBody(u.getUsed(), u.getMax() == 0 ? null : u.getMax());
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

    static String incomeType(IncomeType value) {
        return domainName(value, INCOME_TYPE);
    }

    static SaleTaxesBody taxes(SaleTaxes t) {
        return new SaleTaxesBody(t.getSelectiveTax(), t.getOtherTaxes(), t.getLegalTip());
    }

    /** {@code -issueDate} (most recent first, default) or {@code issueDate}. */
    public static InvoiceSort parseSort(String value) {
        return switch (value) {
            case "-issueDate" -> InvoiceSort.INVOICE_SORT_ISSUE_DATE_DESC;
            case "issueDate" -> InvoiceSort.INVOICE_SORT_ISSUE_DATE_ASC;
            default -> null;
        };
    }

    public static InvoicePageBody invoices(ListInvoicesResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new InvoicePageBody(r.getInvoicesList().stream().map(InvoiceRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            r.hasSummary() ? new InvoiceTotalsBody(s.getInvoiced(), s.getCollected(), s.getOutstanding(), s.getCount()) : null);
    }

    private static InvoiceListItemBody listItem(InvoiceSummary s) {
        return new InvoiceListItemBody(
            s.getId(),
            s.getNumber(),
            s.getCustomerId(),
            s.getCustomerName(),
            s.getIssueDate(),
            emptyToNull(s.getDueDate()),
            domainName(s.getPaymentCondition(), PAYMENT_CONDITION),
            s.getTotal(),
            s.getBalance(),
            paymentStatus(s.getPaymentStatus()),
            domainName(s.getStatus(), STATUS),
            electronicStatus(s.getElectronicStatus()),
            s.getCredited());
    }

    public static InvoiceBody detail(InvoiceResponse r) {
        return new InvoiceBody(
            r.getId(),
            r.getCompanyId(),
            r.getNumber(),
            domainName(r.getStatus(), STATUS),
            domainName(r.getReceiptType(), RECEIPT_TYPE),
            emptyToNull(r.getNcf()),
            r.getCustomerId(),
            r.getCustomerName(),
            emptyToNull(r.getCustomerTaxId()),
            domainName(r.getPaymentCondition(), PAYMENT_CONDITION),
            r.getIssueDate(),
            emptyToNull(r.getDueDate()),
            emptyToNull(r.getNotes()),
            r.getPaymentMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
                : domainName(r.getPaymentMethod(), "PAYMENT_METHOD_"),
            emptyToNull(r.getPaymentAccountId()),
            emptyToNull(r.getPaymentReference()),
            r.getLinesList().stream().map(InvoiceRestMapper::line).toList(),
            new InvoiceAmountsBody(r.getSubtotal(), r.getDiscount(), r.getItbis(), r.getTotal()),
            r.getBalance(),
            paymentStatus(r.getPaymentStatus()),
            r.getVersion(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            r.hasElectronic() ? electronic(r.getElectronic()) : null,
            emptyToNull(r.getIssuerName()),
            emptyToNull(r.getIssuerTaxId()),
            r.getCredited(),
            r.hasIssuer() ? issuer(r.getIssuer()) : null,
            emptyToNull(r.getNcfExpiresOn()),
            r.getIsrWithheld(),
            r.getItbisWithheld(),
            reference(r.getQuoteId(), r.getQuoteNumber()),
            emptyToNull(r.getRecurringInvoiceId()),
            incomeType(r.getIncomeType()),
            taxes(r.getTaxes()),
            emptyToNull(r.getWarehouseId()));
    }

    public static List<CreditNoteBody> creditNotes(ListCreditNotesResponse r) {
        return r.getCreditNotesList().stream().map(InvoiceRestMapper::creditNote).toList();
    }

    public static CreditNoteBody creditNote(CreditNote n) {
        return new CreditNoteBody(n.getId(), n.getNumber(), n.getNcf(), n.getInvoiceId(), n.getInvoiceNumber(),
            n.getInvoiceNcf(), n.getCustomerName(), emptyToNull(n.getCustomerTaxId()), n.getIssuerName(),
            n.getIssuerTaxId(), n.getIssueDate(), n.getReason(), n.getRestocked(),
            n.getLinesList().stream().map(l -> {
                var c = l.getCredited();
                return new CreditNoteBody.Line(l.getLine(), c.getProductName(), domainName(c.getProductType(), PRODUCT_TYPE),
                    c.getQuantity(), c.getUnitPrice(), c.getDiscountPercent(), c.getItbisRate(), c.getItbisExempt(),
                    c.getSubtotal(), c.getDiscount(), c.getItbis(), c.getTotal(), emptyToNull(c.getUnit()),
                    emptyToNull(c.getLot()), c.getSerialsList());
            }).toList(),
            new InvoiceAmountsBody(n.getSubtotal(), n.getDiscount(), n.getItbis(), n.getTotal()), n.getRefunded(),
            n.getRefundMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
                : domainName(n.getRefundMethod(), "PAYMENT_METHOD_"),
            emptyToNull(n.getRefundAccountId()), emptyToNull(n.getRefundReference()), n.getCreatedBy(),
            instant(n.getCreatedAt()), n.hasElectronic() ? electronic(n.getElectronic()) : null,
            n.hasIssuer() ? issuer(n.getIssuer()) : null, n.getItbisExcluded(), taxes(n.getTaxes()));
    }

    private static IssuerDetailsBody issuer(IssuerDetails i) {
        return new IssuerDetailsBody(emptyToNull(i.getLegalName()), emptyToNull(i.getAddress()),
            emptyToNull(i.getMunicipality()), emptyToNull(i.getProvince()), emptyToNull(i.getEmail()));
    }

    private static ElectronicInvoiceBody electronic(ElectronicInvoice e) {
        return new ElectronicInvoiceBody(electronicStatus(e.getStatus()), emptyToNull(e.getMessage()),
            emptyToNull(e.getSecurityCode()), emptyToNull(e.getQrUrl()),
            e.hasSignedAt() ? instant(e.getSignedAt()) : null, e.getSimulated());
    }

    private static String electronicStatus(ElectronicInvoiceStatus value) {
        return value == ElectronicInvoiceStatus.ELECTRONIC_INVOICE_STATUS_UNSPECIFIED ? null
            : domainName(value, "ELECTRONIC_INVOICE_STATUS_");
    }

    public static FiscalSequencesBody sequences(FiscalSequencesResponse r) {
        return new FiscalSequencesBody(r.getSequencesList().stream()
            .map(s -> new FiscalSequencesBody.Sequence(s.getSeries(), s.getNext(),
                s.getRangeEnd() == 0 ? null : s.getRangeEnd(), emptyToNull(s.getExpiresOn()))).toList(),
            r.getElectronicAvailable(), emptyToNull(r.getSimulatedResult()),
            r.getVoidsList().stream().map(v -> new FiscalSequencesBody.Voided(v.getId(), v.getSeries(), v.getFrom(), v.getTo(),
                v.getReason(), v.getCreatedBy(), instant(v.getCreatedAt()), electronicStatus(v.getStatus()), emptyToNull(v.getMessage()),
                emptyToNull(v.getDgiiType()))).toList());
    }

    static InvoiceLineBody line(InvoiceLine l) {
        return new InvoiceLineBody(l.getProductId(), l.getProductName(), domainName(l.getProductType(), PRODUCT_TYPE),
            l.getQuantity(), l.getUnitPrice(), l.getDiscountPercent(), l.getItbisRate(), l.getItbisExempt(),
            l.getSubtotal(), l.getDiscount(), l.getItbis(), l.getTotal(), emptyToNull(l.getUnit()), emptyToNull(l.getLot()),
            l.getSerialsList());
    }

    /** Drafts have no collection status. */
    private static String paymentStatus(InvoicePaymentStatus value) {
        return value == InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED ? null
            : domainName(value, PAYMENT_STATUS);
    }

    static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpected();
        }
        return name.substring(prefix.length());
    }

    static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    static DocumentRefBody reference(String id, String number) {
        return id.isEmpty() ? null : new DocumentRefBody(id, number);
    }

    static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static StatusRuntimeException unexpected() {
        return Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
    }
}
