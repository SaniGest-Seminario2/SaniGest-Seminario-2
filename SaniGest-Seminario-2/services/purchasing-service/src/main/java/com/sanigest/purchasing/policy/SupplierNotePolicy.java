package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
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

    static final String REQUIRED = "required";
    static final String ITBIS_OVER_RATE = "itbisOverRate";
    static final String ONLY_CREDIT = "onlyCreditNoteReturns";
    static final String REPEATED = "productRepeated";

    private SupplierNotePolicy() {}

    public static void validate(RegisterSupplierNoteCommand command, ValidationErrors errors) {
        if (command.kind() == null) errors.reject("kind", REQUIRED);
        if (command.noteDate() == null) errors.reject("noteDate", REQUIRED);
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
        if (command.purchaseVersion() < 0) errors.reject("purchaseVersion", "notNegativeFeminine");
        if (command.reason() == null) errors.reject("reason", REQUIRED);
        else if (command.reason().length() > MAX_REASON) {
            errors.reject("reason", "maxCharacters(max=" + MAX_REASON + ")");
        }
        if (command.ncf() == null) errors.reject("ncf", REQUIRED);
        else if (!PurchasePolicy.NCF.matcher(command.ncf()).matches()) {
            errors.reject("ncf", "invalidNcf");
        } else if (command.kind() != null && !command.kind().matches(command.ncf())) {
            errors.reject("ncf", "ncfPrefix(series=" + command.kind().series() + ")");
        }
        validateAmounts(command, errors);
        validateReturned(command, errors);

        String reference = command.settlement().reference();
        if (reference != null && reference.length() > SupplierPaymentPolicy.MAX_REFERENCE) {
            errors.reject("paymentReference",
                "maxCharacters(max=" + SupplierPaymentPolicy.MAX_REFERENCE + ")");
        } else if (command.settlement().method() != null && command.settlement().method()
            .requiresReference() && reference == null) {
            errors.reject("paymentReference", SupplierPaymentPolicy.REFERENCE_REQUIRED);
        }
    }

    /** ITBIS of the purchase left after {@code notes}: a credit one lowers it and a debit one raises it. */
    public static BigDecimal itbisLeft(Purchase purchase, List<SupplierNote> notes) {
        return notes.stream().map(supplierNote -> supplierNote.getKind() == SupplierNoteKind.DEBIT
            ? supplierNote.getItbis() : supplierNote.getItbis().negate())
            .reduce(purchase.getItbis(), BigDecimal::add);
    }

    private static void validateAmounts(RegisterSupplierNoteCommand command, ValidationErrors errors) {
        boolean valid = PurchasePolicy.validateMoney(command.goodsAmount(), "goodsAmount", errors)
            & PurchasePolicy.validateMoney(command.servicesAmount(), "servicesAmount", errors)
            & PurchasePolicy.validateMoney(command.itbis(), "itbis", errors)
            & PurchasePolicy.validateMoney(command.taxes().selectiveTax(), "taxes.selectiveTax", errors)
            & PurchasePolicy.validateMoney(command.taxes().otherTaxes(), "taxes.otherTaxes", errors)
            & PurchasePolicy.validateMoney(command.taxes().legalTip(), "taxes.legalTip", errors);
        if (!valid) return;
        if (command.net().signum() == 0) {
            errors.reject("goodsAmount", PurchasePolicy.POSITIVE);
            return;
        }
        var most = command.net().multiply(PurchasePolicy.MAX_ITBIS_RATE).movePointLeft(2)
            .setScale(2, RoundingMode.HALF_UP);
        if (command.itbis().compareTo(most.add(ITBIS_TOLERANCE)) > 0) errors.reject("itbis", ITBIS_OVER_RATE);
    }

    private static void validateReturned(RegisterSupplierNoteCommand command, ValidationErrors errors) {
        if (command.returned().isEmpty()) {
            if (command.warehouseId() != null) errors.reject("warehouseId", PurchasePolicy.NOT_ALLOWED);
            return;
        }
        if (command.kind() == SupplierNoteKind.DEBIT) {
            errors.reject("returned", ONLY_CREDIT);
            return;
        }
        if (command.returned().size() > PurchasePolicy.MAX_LINES) {
            errors.reject("returned", "maxLines(max=" + PurchasePolicy.MAX_LINES + ")");
            return;
        }
        var seen = new HashSet<UUID>();
        for (int i = 0; i < command.returned().size(); i++) {
            var line = command.returned().get(i);
            String path = "returned[" + i + "].";
            if (line.productId() == null) errors.reject(path + "productId", REQUIRED);
            else if (!seen.add(line.productId())) errors.reject(path + "productId", REPEATED);
            PurchasePolicy.validatePositive(line.quantity(), PurchasePolicy.MAX_QUANTITY_DECIMALS, path + "quantity",
                errors);
        }
    }
}
