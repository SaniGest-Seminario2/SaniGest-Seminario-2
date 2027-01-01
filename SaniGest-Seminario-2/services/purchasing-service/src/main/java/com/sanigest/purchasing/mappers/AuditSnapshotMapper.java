package com.sanigest.purchasing.mappers;

import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.contract.audit.event.LineDescription;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;

import java.util.List;

/**
 * What the audit log compares of each document. The codes of the fields are part of what is stored: the screens translate them,
 * so they are not renamed. The header goes before the lines: of a very long document, what is left out is the last lines.
 */
public final class AuditSnapshotMapper {

    private AuditSnapshotMapper() {}

    public static DocumentSnapshot of(Purchase purchase) {
        var taxes = purchase.getTaxes();
        var snapshot = new DocumentSnapshot()
            .with("status", purchase.getStatus())
            .with("type", purchase.getType())
            .with("supplierName", purchase.getSupplierName())
            .with("documentDate", purchase.getDocumentDate())
            .with("supplierInvoiceNumber", purchase.getSupplierInvoiceNumber())
            .with("receiptType", purchase.getReceiptType())
            .with("ncf", purchase.getNcf())
            .with("paymentCondition", purchase.getPaymentCondition())
            .with("dueDate", purchase.getDueDate())
            .with("paymentMethod", purchase.getPaymentMethod())
            .with("paymentAccountId", purchase.getPaymentAccountId())
            .with("paymentReference", purchase.getPaymentReference())
            .with("receptionStatus", purchase.getReceptionStatus())
            .with("warehouse", purchase.getWarehouse())
            .with("warehouseId", purchase.getWarehouseId())
            .with("assetCategory", purchase.getAssetCategory())
            .with("expenseCategory", purchase.getExpenseCategory())
            .with("expenseConcept", purchase.getExpenseConcept())
            .with("costType", purchase.getCostType())
            .with("notes", purchase.getNotes())
            .with("subtotal", purchase.getSubtotal())
            .withPositive("discount", purchase.getDiscount())
            .with("itbis", purchase.getItbis())
            .withPositive("selectiveTax", taxes.selectiveTax())
            .withPositive("otherTaxes", taxes.otherTaxes())
            .withPositive("legalTip", taxes.legalTip())
            .withPositive("itbisToCost", taxes.itbisToCost())
            .withPositive("itbisProportional", taxes.itbisProportional())
            .with("total", purchase.getTotal())
            .withPositive("isrWithheld", purchase.getIsrWithheld())
            .withPositive("itbisWithheld", purchase.getItbisWithheld());
        for (var line : purchase.getLines()) snapshot.withLine("lines", keyOf(line), describe(line));
        return snapshot;
    }

    /** What a payment or a note moves of a registered purchase, which is otherwise immutable. */
    public static DocumentSnapshot ofBalance(Purchase purchase) {
        return new DocumentSnapshot()
            .with("balance", purchase.getBalance())
            .withPositive("credited", purchase.getCredited())
            .withPositive("debited", purchase.getDebited())
            .with("paymentStatus", purchase.getPaymentStatus());
    }

    /** What a reception moves of a registered purchase. */
    public static DocumentSnapshot ofReceptionStatus(Purchase purchase) {
        return new DocumentSnapshot().with("receptionStatus", purchase.getReceptionStatus());
    }

    /** {@link #ofReceptionStatus} plus what arrived. */
    public static DocumentSnapshot of(PurchaseReception reception, Purchase purchase) {
        var snapshot = ofReceptionStatus(purchase)
            .with("receptionNumber", reception.getNumber())
            .with("receptionDate", reception.getReceptionDate())
            .with("warehouseId", reception.getWarehouseId())
            .with("notes", reception.getNotes());
        return addProducts(snapshot, "received", reception.getLines());
    }

    public static DocumentSnapshot of(SupplierNote note, Purchase purchase) {
        var taxes = note.getTaxes();
        var snapshot = new DocumentSnapshot()
            .with("type", note.getKind())
            .with("ncf", note.getNcf())
            .with("purchaseNumber", purchase.getNumber())
            .with("supplierName", purchase.getSupplierName())
            .with("noteDate", note.getNoteDate())
            .withPositive("goodsAmount", note.getGoodsAmount())
            .withPositive("servicesAmount", note.getServicesAmount())
            .with("itbis", note.getItbis())
            .withPositive("selectiveTax", taxes.selectiveTax())
            .withPositive("otherTaxes", taxes.otherTaxes())
            .withPositive("legalTip", taxes.legalTip())
            .with("total", note.getTotal())
            .withPositive("settled", note.getSettled())
            .with("paymentMethod", note.getPaymentMethod())
            .with("paymentAccountId", note.getPaymentAccountId())
            .with("paymentReference", note.getPaymentReference())
            .with("warehouseId", note.getWarehouseId());
        return addProducts(snapshot, "returned", note.getReturned());
    }

    public static DocumentSnapshot of(SupplierPayment payment, Purchase purchase) {
        return new DocumentSnapshot()
            .with("purchaseNumber", purchase.getNumber())
            .with("supplierName", purchase.getSupplierName())
            .with("paymentDate", payment.getPaymentDate())
            .with("amount", payment.getAmount())
            .withPositive("isrWithheld", payment.getWithholding().getIsrAmount())
            .withPositive("itbisWithheld", payment.getWithholding().getItbisAmount())
            .with("paymentMethod", payment.getMethod())
            .with("accountId", payment.getAccountId())
            .with("reference", payment.getReference())
            .with("notes", payment.getNotes());
    }

    /** Of the email and the phone, the log only tells that they changed. */
    public static DocumentSnapshot of(Supplier supplier) {
        return new DocumentSnapshot()
            .with("name", supplier.getName())
            .with("taxId", supplier.getTaxId())
            .with("status", supplier.getStatus())
            .with("supplyType", supplier.getSupplyType())
            .with("category", supplier.getCategory())
            .with("paymentTerm", supplier.getPaymentTerm())
            .with("creditTermDays", supplier.getCreditTermDays())
            .with("contactName", supplier.getContactName())
            .withHidden("email", supplier.getEmail())
            .withHidden("phone", supplier.getPhone())
            .with("address", supplier.getAddress())
            .with("notes", supplier.getNotes());
    }

    /** What is bought without being in the catalog has no product: its description says which line it is. */
    private static Object keyOf(PurchaseLine line) {
        return line.getProductId() == null ? line.getDescription() : line.getProductId();
    }

    private static LineDescription describe(PurchaseLine line) {
        return new LineDescription(line.label()).quantity(line.getQuantity(), line.getUnitCost())
            .discount(line.getDiscountPercent()).itbis(line.getItbisRate());
    }

    private static DocumentSnapshot addProducts(DocumentSnapshot snapshot, String group, List<PurchaseReceptionLine> lines) {
        lines.forEach(line -> snapshot.withLine(group, line.getProductId(), new LineDescription(line.getProductName())
            .quantity(line.getQuantity()).lot(line.getLot()).serials(line.getSerials())));
        return snapshot;
    }
}
