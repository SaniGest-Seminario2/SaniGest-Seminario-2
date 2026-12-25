package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.AssetCategory;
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
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.ReceiptType;
import com.sanigest.contract.purchasing.v1.Reception;
import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.gateway.dtos.PurchaseBody;
import com.sanigest.gateway.dtos.PurchaseExpenseBody;
import com.sanigest.gateway.dtos.PurchaseLineBody;
import com.sanigest.gateway.dtos.PurchaseListItemBody;
import com.sanigest.gateway.dtos.PurchasePageBody;
import com.sanigest.gateway.dtos.PurchaseReceptionsBody;
import com.sanigest.gateway.dtos.PurchaseTotalsBody;
import com.sanigest.gateway.dtos.ReceptionBody;
import com.sanigest.gateway.dtos.RegisteredReceptionBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de compras y gastos. En REST los enums van sin prefijo ({@code EXPENSE}); en el contrato, con
 * él ({@code PURCHASE_TYPE_EXPENSE}). Un valor desconocido en la respuesta indica contratos desalineados (INTERNAL).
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

    /** {@code -documentDate} (más recientes primero, por defecto) o {@code documentDate}. */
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
            r.getPaymentMethod() == SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED ? null
                : domainName(r.getPaymentMethod(), "SUPPLIER_PAYMENT_METHOD_"),
            emptyToNull(r.getPaymentAccountId()),
            emptyToNull(r.getPaymentReference()),
            r.getLinesList().stream().map(PurchaseRestMapper::line).toList(),
            // Opcionales por tipo: UNSPECIFIED significa "no aplica", no un contrato desalineado.
            r.getReceptionStatus() == ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED ? null
                : domainName(r.getReceptionStatus(), RECEPTION_STATUS),
            emptyToNull(r.getWarehouse()),
            r.getAssetCategory() == AssetCategory.ASSET_CATEGORY_UNSPECIFIED ? null
                : domainName(r.getAssetCategory(), ASSET_CATEGORY),
            r.hasExpense() ? new PurchaseExpenseBody(
                domainName(r.getExpense().getCategory(), EXPENSE_CATEGORY),
                r.getExpense().getConcept(),
                r.getExpense().getAmount(),
                r.getExpense().getItbisRate(),
                r.getExpense().getItbis(),
                r.getExpense().getTotal()) : null,
            r.getSubtotal(),
            r.getDiscount(),
            r.getItbis(),
            r.getTotal(),
            r.getBalance(),
            paymentStatus(r.getPaymentStatus()),
            r.getVersion(),
            r.getCreatedBy(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null);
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
            r.getLinesList().stream().map(l -> new ReceptionBody.Line(l.getProductId(), l.getProductName(),
                l.getQuantity())).toList(),
            r.getCreatedBy(), r.hasCreatedAt() ? instant(r.getCreatedAt()) : null);
    }

    private static PurchaseLineBody line(PurchaseLine l) {
        return new PurchaseLineBody(emptyToNull(l.getProductId()), emptyToNull(l.getProductName()),
            emptyToNull(l.getDescription()), l.getQuantity(), l.getUnitCost(), l.getDiscountPercent(),
            l.getItbisRate(), l.getSubtotal(), l.getDiscount(), l.getItbis(), l.getTotal());
    }

    /** Los borradores no tienen estado de pago. */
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
        return Status.INTERNAL.withDescription("Respuesta de Purchasing Service no reconocida").asRuntimeException();
    }
}
