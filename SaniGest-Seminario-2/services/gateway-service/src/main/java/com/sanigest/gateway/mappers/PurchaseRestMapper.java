package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.AddedTaxes;
import com.sanigest.contract.purchasing.v1.AssetCategory;
import com.sanigest.contract.purchasing.v1.CostType;
import com.sanigest.contract.purchasing.v1.ExpenseCategory;
import com.sanigest.contract.purchasing.v1.ListPurchasesResponse;
import com.sanigest.contract.purchasing.v1.PaymentCondition;
import com.sanigest.contract.purchasing.v1.PurchaseLine;
import com.sanigest.contract.purchasing.v1.PurchaseListStatus;
import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseReceptions;
import com.sanigest.contract.purchasing.v1.PurchaseResponse;
import com.sanigest.contract.purchasing.v1.PurchaseSort;
import com.sanigest.contract.purchasing.v1.PurchaseStatus;
import com.sanigest.contract.purchasing.v1.PurchaseSummary;
import com.sanigest.contract.purchasing.v1.PurchaseTaxes;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.ReceiptType;
import com.sanigest.contract.purchasing.v1.Reception;
import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.SupplierNote;
import com.sanigest.contract.purchasing.v1.SupplierNoteKind;
import com.sanigest.contract.purchasing.v1.SupplierNotes;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.gateway.dtos.AddedTaxesBody;
import com.sanigest.gateway.dtos.PurchaseBody;
import com.sanigest.gateway.dtos.PurchaseExpenseBody;
import com.sanigest.gateway.dtos.PurchaseLineBody;
import com.sanigest.gateway.dtos.PurchaseListItemBody;
import com.sanigest.gateway.dtos.PurchasePageBody;
import com.sanigest.gateway.dtos.PurchaseReceptionsBody;
import com.sanigest.gateway.dtos.PurchaseTaxesBody;
import com.sanigest.gateway.dtos.PurchaseTotalsBody;
import com.sanigest.gateway.dtos.ReceptionBody;
import com.sanigest.gateway.dtos.RegisteredReceptionBody;
import com.sanigest.gateway.dtos.SupplierNoteBody;
import com.sanigest.gateway.dtos.SupplierNotesBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of purchases and expenses. In REST enums have no prefix ({@code EXPENSE}); in the contract,
 * they do ({@code PURCHASE_TYPE_EXPENSE}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class PurchaseRestMapper {

    public static final String TYPES = "PURCHASE, EXPENSE, ASSET";
    public static final String STATUSES = "DRAFT, REGISTERED";
    public static final String LIST_STATUSES = "PAID, PENDING, PARTIAL, DRAFT";
    public static final String RECEIPT_TYPES = "CREDITO_FISCAL, CONSUMO, COMPRAS, GASTOS_MENORES, OTRO";
    public static final String PAYMENT_CONDITIONS = "CASH, CREDIT";
    public static final String RECEPTION_STATUSES = "PENDING, COMPLETE, PARTIAL";
    public static final String EXPENSE_CATEGORIES = "ELECTRICITY, RENT, TELECOM, TRANSPORT, MAINTENANCE, ADVERTISING, "
        + "PROFESSIONAL_SERVICES, OTHER";
    public static final String ASSET_CATEGORIES = "IT_EQUIPMENT, FURNITURE, MACHINERY, VEHICLES, OTHER";
    public static final String COST_TYPES = "PERSONNEL, WORK_SUPPLIES_SERVICES, LEASES, FIXED_ASSETS, REPRESENTATION, "
        + "OTHER_DEDUCTIONS, FINANCIAL, EXTRAORDINARY, COST_OF_SALES, ASSET_ACQUISITION, INSURANCE";
    public static final String NOTE_KINDS = "CREDIT, DEBIT";
    public static final String SORTS = "-documentDate, documentDate";

    private static final String TYPE = "PURCHASE_TYPE_";
    private static final String STATUS = "PURCHASE_STATUS_";
    private static final String LIST_STATUS = "PURCHASE_LIST_STATUS_";
    private static final String PAYMENT_STATUS = "PURCHASE_PAYMENT_STATUS_";
    private static final String RECEIPT_TYPE = "RECEIPT_TYPE_";
    private static final String PAYMENT_CONDITION = "PAYMENT_CONDITION_";
    private static final String RECEPTION_STATUS = "RECEPTION_STATUS_";
    private static final String EXPENSE_CATEGORY = "EXPENSE_CATEGORY_";
    private static final String ASSET_CATEGORY = "ASSET_CATEGORY_";
    private static final String COST_TYPE = "COST_TYPE_";
    private static final String NOTE_KIND = "SUPPLIER_NOTE_KIND_";
    private static final String PAYMENT_METHOD = "SUPPLIER_PAYMENT_METHOD_";

    private PurchaseRestMapper() {}

    public static PurchaseType parseType(String value) {
        return parse(value, TYPE, PurchaseType.class, PurchaseType.PURCHASE_TYPE_UNSPECIFIED);
    }

    public static PurchaseStatus parseStatus(String value) {
        return parse(value, STATUS, PurchaseStatus.class, PurchaseStatus.PURCHASE_STATUS_UNSPECIFIED);
    }

    public static PurchaseListStatus parseListStatus(String value) {
        return parse(value, LIST_STATUS, PurchaseListStatus.class, PurchaseListStatus.PURCHASE_LIST_STATUS_UNSPECIFIED);
    }

    public static ReceiptType parseReceiptType(String value) {
        return parse(value, RECEIPT_TYPE, ReceiptType.class, ReceiptType.RECEIPT_TYPE_UNSPECIFIED);
    }

    public static PaymentCondition parsePaymentCondition(String value) {
        return parse(value, PAYMENT_CONDITION, PaymentCondition.class, PaymentCondition.PAYMENT_CONDITION_UNSPECIFIED);
    }

    public static ReceptionStatus parseReceptionStatus(String value) {
        return parse(value, RECEPTION_STATUS, ReceptionStatus.class, ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED);
    }

    public static ExpenseCategory parseExpenseCategory(String value) {
        return parse(value, EXPENSE_CATEGORY, ExpenseCategory.class, ExpenseCategory.EXPENSE_CATEGORY_UNSPECIFIED);
    }

    public static AssetCategory parseAssetCategory(String value) {
        return parse(value, ASSET_CATEGORY, AssetCategory.class, AssetCategory.ASSET_CATEGORY_UNSPECIFIED);
    }

    public static CostType parseCostType(String value) {
        return parse(value, COST_TYPE, CostType.class, CostType.COST_TYPE_UNSPECIFIED);
    }

    public static SupplierNoteKind parseNoteKind(String value) {
        return parse(value, NOTE_KIND, SupplierNoteKind.class, SupplierNoteKind.SUPPLIER_NOTE_KIND_UNSPECIFIED);
    }

    /** {@code -documentDate} (most recent first, default) or {@code documentDate}. */
    public static PurchaseSort parseSort(String value) {
        return switch (value) {
            case "-documentDate" -> PurchaseSort.PURCHASE_SORT_DOCUMENT_DATE_DESC;
            case "documentDate" -> PurchaseSort.PURCHASE_SORT_DOCUMENT_DATE_ASC;
            default -> null;
        };
    }

    public static PurchasePageBody purchases(ListPurchasesResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new PurchasePageBody(r.getPurchasesList().stream().map(PurchaseRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new PurchaseTotalsBody(s.getPurchases(), s.getExpenses(), s.getAssets(), s.getOutstanding(), s.getPaid(),
                s.getTotal()));
    }

    private static PurchaseListItemBody listItem(PurchaseSummary s) {
        return new PurchaseListItemBody(
            s.getId(),
            s.getNumber(),
            s.getConcept(),
            s.getLineCount(),
            s.getSupplierId(),
            s.getSupplierName(),
            s.getDocumentDate(),
            domainName(s.getType(), TYPE),
            s.getTotal(),
            s.getCredited(),
            s.getDebited(),
            s.getBalance(),
            paymentStatus(s.getPaymentStatus()),
            domainName(s.getStatus(), STATUS));
    }

    public static PurchaseBody detail(PurchaseResponse r) {
        return new PurchaseBody(
            r.getId(),
            r.getCompanyId(),
            r.getNumber(),
            domainName(r.getType(), TYPE),
            domainName(r.getStatus(), STATUS),
            r.getSupplierId(),
            r.getSupplierName(),
            r.getDocumentDate(),
            emptyToNull(r.getSupplierInvoiceNumber()),
            domainName(r.getReceiptType(), RECEIPT_TYPE),
            emptyToNull(r.getNcf()),
            domainName(r.getPaymentCondition(), PAYMENT_CONDITION),
            emptyToNull(r.getDueDate()),
            emptyToNull(r.getNotes()),
            paymentMethod(r.getPaymentMethod()),
            emptyToNull(r.getPaymentAccountId()),
            emptyToNull(r.getPaymentReference()),
            r.getLinesList().stream().map(PurchaseRestMapper::line).toList(),
            // Optional per type: UNSPECIFIED means "not applicable", not a misaligned contract.
            r.getReceptionStatus() == ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED ? null
                : domainName(r.getReceptionStatus(), RECEPTION_STATUS),
            emptyToNull(r.getWarehouse()),
            emptyToNull(r.getWarehouseId()),
            r.getAssetCategory() == AssetCategory.ASSET_CATEGORY_UNSPECIFIED ? null
                : domainName(r.getAssetCategory(), ASSET_CATEGORY),
            r.hasExpense() ? new PurchaseExpenseBody(
                domainName(r.getExpense().getCategory(), EXPENSE_CATEGORY),
                r.getExpense().getConcept(),
                r.getExpense().getAmount(),
                r.getExpense().getItbisRate(),
                r.getExpense().getItbis(),
                r.getExpense().getTotal()) : null,
            domainName(r.getCostType(), COST_TYPE),
            r.getGoodsAmount(),
            r.getServicesAmount(),
            r.getSubtotal(),
            r.getDiscount(),
            r.getItbis(),
            r.getTotal(),
            r.getCredited(),
            r.getDebited(),
            r.getBalance(),
            paymentStatus(r.getPaymentStatus()),
            r.getVersion(),
            r.getCreatedBy(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            r.getIsrWithheld(),
            r.getItbisWithheld(),
            taxes(r.getTaxes()));
    }

    static PurchaseTaxesBody taxes(PurchaseTaxes t) {
        return new PurchaseTaxesBody(t.getSelectiveTax(), t.getOtherTaxes(), t.getLegalTip(), t.getItbisToCost(),
            t.getItbisProportional());
    }

    static AddedTaxesBody taxes(AddedTaxes t) {
        return new AddedTaxesBody(t.getSelectiveTax(), t.getOtherTaxes(), t.getLegalTip());
    }

    public static PurchaseReceptionsBody receptions(PurchaseReceptions r) {
        return new PurchaseReceptionsBody(r.getPurchaseId(), domainName(r.getReceptionStatus(), RECEPTION_STATUS),
            r.getPurchaseVersion(),
            r.getProductsList().stream().map(p -> new PurchaseReceptionsBody.Product(p.getProductId(), p.getProductName(),
                p.getOrdered(), p.getReceived(), p.getPending())).toList(),
            r.getReceptionsList().stream().map(PurchaseRestMapper::reception).toList());
    }

    public static RegisteredReceptionBody registeredReception(RegisterReceptionResponse r) {
        return new RegisteredReceptionBody(reception(r.getReception()), receptions(r.getDetail()));
    }

    private static ReceptionBody reception(Reception r) {
        return new ReceptionBody(r.getId(), r.getNumber(), r.getReceptionDate(), emptyToNull(r.getNotes()),
            r.getLinesList().stream().map(l -> new ReceptionBody.ReceivedLine(l.getProductId(), l.getProductName(),
                l.getQuantity(), emptyToNull(l.getLot()), emptyToNull(l.getExpiresOn()), l.getSerialsList())).toList(),
            r.getCreatedBy(), r.hasCreatedAt() ? instant(r.getCreatedAt()) : null, emptyToNull(r.getWarehouseId()));
    }

    public static SupplierNotesBody notes(SupplierNotes r) {
        return new SupplierNotesBody(r.getPurchaseId(), r.getPurchaseVersion(),
            r.getNotesList().stream().map(PurchaseRestMapper::note).toList(),
            r.getReturnableList().stream().map(p -> new ReceptionBody.Line(p.getProductId(), p.getProductName(),
                p.getQuantity(), p.getSerialsList())).toList());
    }

    public static SupplierNoteBody note(SupplierNote n) {
        return new SupplierNoteBody(n.getId(), n.getNumber(), domainName(n.getKind(), NOTE_KIND), n.getNcf(),
            n.getNoteDate(), n.getReason(), n.getGoodsAmount(), n.getServicesAmount(), n.getItbis(),
            taxes(n.getTaxes()), n.getTotal(), n.getSettled(), paymentMethod(n.getPaymentMethod()), emptyToNull(n.getPaymentAccountId()),
            emptyToNull(n.getPaymentReference()),
            n.getReturnedList().stream().map(l -> new ReceptionBody.Line(l.getProductId(), l.getProductName(),
                l.getQuantity(), l.getSerialsList())).toList(),
            n.getCreatedBy(), n.hasCreatedAt() ? instant(n.getCreatedAt()) : null, emptyToNull(n.getWarehouseId()));
    }

    /** Without a method: on credit, or a note that moved no money. */
    private static String paymentMethod(SupplierPaymentMethod value) {
        return value == SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED ? null
            : domainName(value, PAYMENT_METHOD);
    }

    private static PurchaseLineBody line(PurchaseLine l) {
        return new PurchaseLineBody(emptyToNull(l.getProductId()), emptyToNull(l.getProductName()),
            emptyToNull(l.getDescription()), l.getQuantity(), l.getUnitCost(), l.getDiscountPercent(),
            l.getItbisRate(), l.getSubtotal(), l.getDiscount(), l.getItbis(), l.getTotal());
    }

    /** Drafts have no payment status. */
    private static String paymentStatus(PurchasePaymentStatus value) {
        return value == PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_UNSPECIFIED ? null
            : domainName(value, PAYMENT_STATUS);
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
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

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpected();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static StatusRuntimeException unexpected() {
        return Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
    }
}
