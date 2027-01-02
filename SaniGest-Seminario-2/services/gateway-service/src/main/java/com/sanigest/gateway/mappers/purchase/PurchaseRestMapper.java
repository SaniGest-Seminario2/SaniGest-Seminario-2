package com.sanigest.gateway.mappers.purchase;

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
import com.sanigest.gateway.dtos.purchase.AddedTaxesBody;
import com.sanigest.gateway.dtos.purchase.PurchaseBody;
import com.sanigest.gateway.dtos.purchase.PurchaseExpenseBody;
import com.sanigest.gateway.dtos.purchase.PurchaseLineBody;
import com.sanigest.gateway.dtos.purchase.PurchaseListItemBody;
import com.sanigest.gateway.dtos.purchase.PurchasePageBody;
import com.sanigest.gateway.dtos.purchase.PurchaseReceptionsBody;
import com.sanigest.gateway.dtos.purchase.PurchaseTaxesBody;
import com.sanigest.gateway.dtos.purchase.PurchaseTotalsBody;
import com.sanigest.gateway.dtos.purchase.ReceptionBody;
import com.sanigest.gateway.dtos.purchase.RegisteredReceptionBody;
import com.sanigest.gateway.dtos.purchase.SupplierNoteBody;
import com.sanigest.gateway.dtos.purchase.SupplierNotesBody;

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

    public static PurchasePageBody toPurchases(ListPurchasesResponse response) {
        var page = response.getPage();
        var purchaseTotals = response.getSummary();
        return new PurchasePageBody(response.getPurchasesList().stream().map(PurchaseRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new PurchaseTotalsBody(purchaseTotals.getPurchases(), purchaseTotals.getExpenses(),
                purchaseTotals.getAssets(), purchaseTotals.getOutstanding(), purchaseTotals.getPaid(),
                purchaseTotals.getTotal()));
    }

    private static PurchaseListItemBody listItem(PurchaseSummary purchaseSummary) {
        return new PurchaseListItemBody(
            purchaseSummary.getId(),
            purchaseSummary.getNumber(),
            purchaseSummary.getConcept(),
            purchaseSummary.getLineCount(),
            purchaseSummary.getSupplierId(),
            purchaseSummary.getSupplierName(),
            purchaseSummary.getDocumentDate(),
            domainName(purchaseSummary.getType(), TYPE),
            purchaseSummary.getTotal(),
            purchaseSummary.getCredited(),
            purchaseSummary.getDebited(),
            purchaseSummary.getBalance(),
            paymentStatus(purchaseSummary.getPaymentStatus()),
            domainName(purchaseSummary.getStatus(), STATUS));
    }

    public static PurchaseBody toDetail(PurchaseResponse response) {
        return new PurchaseBody(
            response.getId(),
            response.getCompanyId(),
            response.getNumber(),
            domainName(response.getType(), TYPE),
            domainName(response.getStatus(), STATUS),
            response.getSupplierId(),
            response.getSupplierName(),
            response.getDocumentDate(),
            emptyToNull(response.getSupplierInvoiceNumber()),
            domainName(response.getReceiptType(), RECEIPT_TYPE),
            emptyToNull(response.getNcf()),
            domainName(response.getPaymentCondition(), PAYMENT_CONDITION),
            emptyToNull(response.getDueDate()),
            emptyToNull(response.getNotes()),
            paymentMethod(response.getPaymentMethod()),
            emptyToNull(response.getPaymentAccountId()),
            emptyToNull(response.getPaymentReference()),
            response.getLinesList().stream().map(PurchaseRestMapper::toLine).toList(),
            // Optional per type: UNSPECIFIED means "not applicable", not a misaligned contract.
            response.getReceptionStatus() == ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED ? null
                : domainName(response.getReceptionStatus(), RECEPTION_STATUS),
            emptyToNull(response.getWarehouse()),
            emptyToNull(response.getWarehouseId()),
            response.getAssetCategory() == AssetCategory.ASSET_CATEGORY_UNSPECIFIED ? null
                : domainName(response.getAssetCategory(), ASSET_CATEGORY),
            response.hasExpense() ? new PurchaseExpenseBody(
                domainName(response.getExpense().getCategory(), EXPENSE_CATEGORY),
                response.getExpense().getConcept(),
                response.getExpense().getAmount(),
                response.getExpense().getItbisRate(),
                response.getExpense().getItbis(),
                response.getExpense().getTotal()) : null,
            domainName(response.getCostType(), COST_TYPE),
            response.getGoodsAmount(),
            response.getServicesAmount(),
            response.getSubtotal(),
            response.getDiscount(),
            response.getItbis(),
            response.getTotal(),
            response.getCredited(),
            response.getDebited(),
            response.getBalance(),
            paymentStatus(response.getPaymentStatus()),
            response.getVersion(),
            response.getCreatedBy(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null,
            response.getIsrWithheld(),
            response.getItbisWithheld(),
            toTaxes(response.getTaxes()));
    }

    public static PurchaseTaxesBody toTaxes(PurchaseTaxes purchaseTaxes) {
        return new PurchaseTaxesBody(purchaseTaxes.getSelectiveTax(), purchaseTaxes.getOtherTaxes(),
            purchaseTaxes.getLegalTip(), purchaseTaxes.getItbisToCost(),
            purchaseTaxes.getItbisProportional());
    }

    public static AddedTaxesBody toTaxes(AddedTaxes addedTaxes) {
        return new AddedTaxesBody(addedTaxes.getSelectiveTax(), addedTaxes.getOtherTaxes(), addedTaxes.getLegalTip());
    }

    public static PurchaseReceptionsBody toReceptions(PurchaseReceptions purchaseReceptions) {
        return new PurchaseReceptionsBody(purchaseReceptions.getPurchaseId(),
            domainName(purchaseReceptions.getReceptionStatus(), RECEPTION_STATUS),
            purchaseReceptions.getPurchaseVersion(),
            purchaseReceptions.getProductsList().stream()
            .map(receptionProduct -> new PurchaseReceptionsBody.Product(receptionProduct.getProductId(),
                receptionProduct.getProductName(),
                receptionProduct.getOrdered(), receptionProduct.getReceived(), receptionProduct.getPending())).toList(),
            purchaseReceptions.getReceptionsList().stream().map(PurchaseRestMapper::toReception).toList());
    }

    public static RegisteredReceptionBody registeredReception(RegisterReceptionResponse response) {
        return new RegisteredReceptionBody(toReception(response.getReception()), toReceptions(response.getDetail()));
    }

    private static ReceptionBody toReception(Reception reception) {
        return new ReceptionBody(reception.getId(), reception.getNumber(), reception.getReceptionDate(),
            emptyToNull(reception.getNotes()),
            reception.getLinesList().stream()
            .map(receptionLine -> new ReceptionBody.ReceivedLine(receptionLine.getProductId(),
                receptionLine.getProductName(),
                receptionLine.getQuantity(), emptyToNull(receptionLine.getLot()),
                emptyToNull(receptionLine.getExpiresOn()), receptionLine.getSerialsList())).toList(),
            reception.getCreatedBy(), reception.hasCreatedAt() ? toInstant(reception.getCreatedAt()) : null,
            emptyToNull(reception.getWarehouseId()));
    }

    public static SupplierNotesBody toNotes(SupplierNotes supplierNotes) {
        return new SupplierNotesBody(supplierNotes.getPurchaseId(), supplierNotes.getPurchaseVersion(),
            supplierNotes.getNotesList().stream().map(PurchaseRestMapper::toNote).toList(),
            supplierNotes.getReturnableList().stream()
            .map(returnableProduct -> new ReceptionBody.Line(returnableProduct.getProductId(),
                returnableProduct.getProductName(),
                returnableProduct.getQuantity(), returnableProduct.getSerialsList())).toList());
    }

    public static SupplierNoteBody toNote(SupplierNote supplierNote) {
        return new SupplierNoteBody(supplierNote.getId(), supplierNote.getNumber(),
            domainName(supplierNote.getKind(), NOTE_KIND), supplierNote.getNcf(),
            supplierNote.getNoteDate(), supplierNote.getReason(), supplierNote.getGoodsAmount(),
            supplierNote.getServicesAmount(), supplierNote.getItbis(),
            toTaxes(supplierNote.getTaxes()), supplierNote.getTotal(), supplierNote.getSettled(),
            paymentMethod(supplierNote.getPaymentMethod()), emptyToNull(supplierNote.getPaymentAccountId()),
            emptyToNull(supplierNote.getPaymentReference()),
            supplierNote.getReturnedList().stream()
            .map(receptionLine -> new ReceptionBody.Line(receptionLine.getProductId(), receptionLine.getProductName(),
                receptionLine.getQuantity(), receptionLine.getSerialsList())).toList(),
            supplierNote.getCreatedBy(), supplierNote.hasCreatedAt() ? toInstant(supplierNote.getCreatedAt()) : null,
            emptyToNull(supplierNote.getWarehouseId()));
    }

    /** Without a method: on credit, or a note that moved no money. */
    private static String paymentMethod(SupplierPaymentMethod value) {
        return value == SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED ? null
            : domainName(value, PAYMENT_METHOD);
    }

    private static PurchaseLineBody toLine(PurchaseLine purchaseLine) {
        return new PurchaseLineBody(emptyToNull(purchaseLine.getProductId()),
            emptyToNull(purchaseLine.getProductName()),
            emptyToNull(purchaseLine.getDescription()), purchaseLine.getQuantity(), purchaseLine.getUnitCost(),
            purchaseLine.getDiscountPercent(),
            purchaseLine.getItbisRate(), purchaseLine.getSubtotal(), purchaseLine.getDiscount(),
            purchaseLine.getItbis(), purchaseLine.getTotal(), emptyToNull(purchaseLine.getUnit()), purchaseLine.getUnitFactor());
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
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpectedResponse();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }

    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
    }
}
