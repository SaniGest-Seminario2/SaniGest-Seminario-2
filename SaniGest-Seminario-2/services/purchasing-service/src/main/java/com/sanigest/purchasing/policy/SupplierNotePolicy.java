package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * Form of a supplier note, without state: {@code SupplierNoteService} checks what depends on the purchase (amounts left,
 * balance, goods received, version) and on the day, with the row locked. The values the mapper could not parse arrive
 * {@code null} and already reported.
 */
public final class SupplierNotePolicy {

    public static final int MAX_REASON = 500;
    /** Margin over 18 %: the supplier rounds the ITBIS per line and its sum may vary by cents. */
    static final BigDecimal ITBIS_TOLERANCE = BigDecimal.ONE;

    static final String REQUIRED = "Es obligatorio";
    static final String ITBIS_OVER_RATE = "No puede superar el 18 % del importe";
    static final String ONLY_CREDIT = "Solo una nota de crédito devuelve mercancía";
    static final String REPEATED = "El producto está repetido";

    private SupplierNotePolicy() {}

    public static void validate(RegisterSupplierNoteCommand c, ValidationErrors errors) {
        if (c.kind() == null) errors.reject("kind", REQUIRED);
        if (c.noteDate() == null) errors.reject("noteDate", REQUIRED);
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
        if (c.purchaseVersion() < 0) errors.reject("purchaseVersion", "No puede ser negativa");
        if (c.reason() == null) errors.reject("reason", REQUIRED);
        else if (c.reason().length() > MAX_REASON) {
            errors.reject("reason", "Debe tener como máximo " + MAX_REASON + " caracteres");
        }
        if (c.ncf() == null) errors.reject("ncf", REQUIRED);
        else if (!PurchasePolicy.NCF.matcher(c.ncf()).matches()) {
            errors.reject("ncf", "Formato inválido: B + 10 dígitos o E + 12 dígitos");
        } else if (c.kind() != null && !c.kind().matches(c.ncf())) {
            errors.reject("ncf", "Debe empezar con " + c.kind().series());
        }
        amounts(c, errors);
        returned(c, errors);

        String reference = c.settlement().reference();
        if (reference != null && reference.length() > SupplierPaymentPolicy.MAX_REFERENCE) {
            errors.reject("paymentReference",
                "Debe tener como máximo " + SupplierPaymentPolicy.MAX_REFERENCE + " caracteres");
        } else if (c.settlement().method() != null && c.settlement().method().requiresReference() && reference == null) {
            errors.reject("paymentReference", SupplierPaymentPolicy.REFERENCE_REQUIRED);
        }
    }

    /** ITBIS of the purchase left after {@code notes}: a credit one lowers it and a debit one raises it. */
    public static BigDecimal itbisLeft(Purchase purchase, List<SupplierNote> notes) {
        return notes.stream().map(n -> n.getKind() == SupplierNoteKind.DEBIT ? n.getItbis() : n.getItbis().negate())
            .reduce(purchase.getItbis(), BigDecimal::add);
    }

    private static void amounts(RegisterSupplierNoteCommand c, ValidationErrors errors) {
        boolean ok = PurchasePolicy.money(c.goodsAmount(), "goodsAmount", errors)
            & PurchasePolicy.money(c.servicesAmount(), "servicesAmount", errors)
            & PurchasePolicy.money(c.itbis(), "itbis", errors)
            & PurchasePolicy.money(c.taxes().selectiveTax(), "taxes.selectiveTax", errors)
            & PurchasePolicy.money(c.taxes().otherTaxes(), "taxes.otherTaxes", errors)
            & PurchasePolicy.money(c.taxes().legalTip(), "taxes.legalTip", errors);
        if (!ok) return;
        if (c.net().signum() == 0) {
            errors.reject("goodsAmount", PurchasePolicy.POSITIVE);
            return;
        }
        var most = c.net().multiply(PurchasePolicy.MAX_ITBIS_RATE).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        if (c.itbis().compareTo(most.add(ITBIS_TOLERANCE)) > 0) errors.reject("itbis", ITBIS_OVER_RATE);
    }

    private static void returned(RegisterSupplierNoteCommand c, ValidationErrors errors) {
        if (c.returned().isEmpty()) {
            if (c.warehouseId() != null) errors.reject("warehouseId", PurchasePolicy.NOT_ALLOWED);
            return;
        }
        if (c.kind() == SupplierNoteKind.DEBIT) {
            errors.reject("returned", ONLY_CREDIT);
            return;
        }
        if (c.returned().size() > PurchasePolicy.MAX_LINES) {
            errors.reject("returned", "Debe tener como máximo " + PurchasePolicy.MAX_LINES + " líneas");
            return;
        }
        var seen = new HashSet<UUID>();
        for (int i = 0; i < c.returned().size(); i++) {
            var line = c.returned().get(i);
            String path = "returned[" + i + "].";
            if (line.productId() == null) errors.reject(path + "productId", REQUIRED);
            else if (!seen.add(line.productId())) errors.reject(path + "productId", REPEATED);
            PurchasePolicy.positive(line.quantity(), PurchasePolicy.MAX_QUANTITY_DECIMALS, path + "quantity", errors);
        }
    }
}
