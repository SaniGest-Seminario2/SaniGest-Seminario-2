package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Business rules of an invoice, the same for drafts and issued ones. Without state or dependencies: it accumulates the
 * errors in {@link ValidationErrors} with paths like {@code lines[0].quantity}. The gRPC mapper already recorded the
 * values it could not interpret (they arrive as {@code null}); here only the absence of those without an earlier error
 * is reported ({@code reject} does not replace an existing one).
 * <p>
 * The rules that depend on other services (active customer with a document, active products) are checked by
 * {@code InvoiceFacade}.
 */
public final class InvoicePolicy {

    public static final int MAX_LINES = 200;
    public static final int MAX_QUANTITY_DECIMALS = 4;
    public static final int MAX_NOTES = 1000;
    /** Limit of the {@code numeric(18,2)} columns: 16 integer digits. */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000000");
    static final BigDecimal HUNDRED = new BigDecimal("100");

    static final String REQUIRED = "Es obligatorio";
    static final String DUE_DATE_CASH = "Solo aplica con pago a crédito";
    static final String ONLY_CASH = "Solo se admite con pago de contado";
    static final String ITBIS_RATE = "Debe ser 18, 16 o 0";
    static final String TAXES_WITHOUT_NET = "Solo se admiten si la factura tiene un importe mayor que 0";
    static final String TOTAL_TOO_LARGE = "El total excede el máximo permitido";
    static final String SPECIAL_REGIME_RATE = "Con el comprobante de regímenes especiales no se cobra ITBIS: debe ser 0";
    static final String EXEMPT_RATE = "Una línea exenta debe tener tasa 0";

    private InvoicePolicy() {}

    public static void validate(InvoiceCommand c, ValidationErrors errors) {
        required(c.customerId(), "customerId", errors);
        required(c.receiptType(), "receiptType", errors);
        required(c.paymentCondition(), "paymentCondition", errors);
        required(c.issueDate(), "issueDate", errors);
        required(c.status(), "status", errors);
        notes(c.notes(), errors);

        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            required(c.dueDate(), "dueDate", errors);
            if (c.dueDate() != null && c.issueDate() != null && c.dueDate().isBefore(c.issueDate())) {
                errors.reject("dueDate", "Debe ser igual o posterior a issueDate");
            }
        } else if (c.paymentCondition() == PaymentCondition.CASH && c.dueDate() != null) {
            errors.reject("dueDate", DUE_DATE_CASH);
        }
        cashPayment(c, errors);

        var amounts = lines(c.lines(), errors);
        if (amounts != null && c.receiptType() == InvoiceReceiptType.REGIMEN_ESPECIAL) withoutItbis(c.lines(), errors);
        if (amounts != null) taxes(c, amounts, errors);
    }

    private static void withoutItbis(List<InvoiceLineCommand> lines, ValidationErrors errors) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).itbisRate().signum() != 0) errors.reject("lines[" + i + "].itbisRate", SPECIAL_REGIME_RATE);
        }
    }

    /** Whoever invoices enters them: SaniGest does not calculate which items they apply to. */
    private static void taxes(InvoiceCommand c, InvoiceCalculator.Amounts amounts, ValidationErrors errors) {
        var t = c.taxes();
        boolean ok = money(t.selectiveTax(), "taxes.selectiveTax", errors)
            & money(t.otherTaxes(), "taxes.otherTaxes", errors)
            & money(t.legalTip(), "taxes.legalTip", errors);
        if (!ok || t.added().signum() == 0) return;
        if (amounts.subtotal().compareTo(amounts.discount()) == 0) {
            // A credit note splits them according to the amount: without it they could not be credited.
            errors.reject("taxes", TAXES_WITHOUT_NET);
        } else if (amounts.total().add(t.added()).compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("taxes", TOTAL_TOO_LARGE);
        }
    }

    static void notes(String notes, ValidationErrors errors) {
        if (notes != null && notes.length() > MAX_NOTES) {
            errors.reject("notes", "Debe tener como máximo " + MAX_NOTES + " caracteres");
        }
    }

    /** An issued cash one says how and where it was collected; a draft can leave it for later. */
    private static void cashPayment(InvoiceCommand c, ValidationErrors errors) {
        var payment = c.cashPayment();
        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            if (payment.method() != null) errors.reject("paymentMethod", ONLY_CASH);
            if (payment.accountId() != null) errors.reject("paymentAccount", ONLY_CASH);
            if (payment.reference() != null) errors.reject("paymentReference", ONLY_CASH);
            return;
        }
        if (payment.reference() != null && payment.reference().length() > PaymentPolicy.MAX_REFERENCE) {
            errors.reject("paymentReference", "Debe tener como máximo " + PaymentPolicy.MAX_REFERENCE + " caracteres");
        }
        if (c.paymentCondition() == PaymentCondition.CASH && c.status() == InvoiceStatus.ISSUED) {
            required(payment.method(), "paymentMethod", errors);
            required(payment.accountId(), "paymentAccount", errors);
            if (payment.method() != null && payment.method().requiresReference() && payment.reference() == null) {
                errors.reject("paymentReference", PaymentPolicy.REFERENCE_REQUIRED);
            }
        }
    }

    /** @return the sum of the lines; {@code null} if any is not valid */
    static InvoiceCalculator.Amounts lines(List<InvoiceLineCommand> lines, ValidationErrors errors) {
        if (lines.isEmpty() || lines.size() > MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + MAX_LINES + " líneas");
            return null;
        }
        var amounts = new ArrayList<InvoiceCalculator.Amounts>();
        for (int i = 0; i < lines.size(); i++) {
            InvoiceLineCommand line = lines.get(i);
            String path = "lines[" + i + "].";
            required(line.productId(), path + "productId", errors);
            boolean ok = positive(line.quantity(), path + "quantity", errors)
                & money(line.unitPrice(), path + "unitPrice", errors)
                & percent(line.discountPercent(), path + "discountPercent", errors)
                & itbisRate(line.itbisRate(), path + "itbisRate", errors);
            if (ok && line.itbisExempt() && line.itbisRate().signum() != 0) {
                errors.reject(path + "itbisRate", EXEMPT_RATE);
                ok = false;
            }
            if (ok) {
                var lineAmounts = InvoiceCalculator.line(line.quantity(), line.unitPrice(), line.discountPercent(),
                    line.itbisRate());
                if (lineAmounts.total().compareTo(MAX_AMOUNT) >= 0
                        || lineAmounts.subtotal().compareTo(MAX_AMOUNT) >= 0) {
                    errors.reject(path + "total", "El importe excede el máximo permitido");
                } else {
                    amounts.add(lineAmounts);
                }
            }
        }
        if (amounts.size() < lines.size()) return null;
        var sum = InvoiceCalculator.sum(amounts);
        if (sum.subtotal().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("lines", TOTAL_TOO_LARGE);
            return null;
        }
        return sum;
    }

    static boolean positive(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() <= 0) return reject(field, "Debe ser mayor que 0", errors);
        if (value.stripTrailingZeros().scale() > MAX_QUANTITY_DECIMALS) {
            return reject(field, "Debe tener como máximo " + MAX_QUANTITY_DECIMALS + " decimales", errors);
        }
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "Excede el máximo permitido", errors);
        return true;
    }

    private static boolean money(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0) return reject(field, "No puede ser negativo", errors);
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "Debe tener como máximo 2 decimales", errors);
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "Excede el máximo permitido", errors);
        return true;
    }

    private static boolean percent(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0 || value.compareTo(HUNDRED) > 0) {
            return reject(field, "Debe estar entre 0 y 100", errors);
        }
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "Debe tener como máximo 2 decimales", errors);
        return true;
    }

    private static boolean itbisRate(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        return TaxRules.isItbisRate(value) || reject(field, ITBIS_RATE, errors);
    }

    private static boolean required(Object value, String field, ValidationErrors errors) {
        if (value == null) {
            errors.reject(field, REQUIRED);
            return false;
        }
        return true;
    }

    private static boolean reject(String field, String message, ValidationErrors errors) {
        errors.reject(field, message);
        return false;
    }
}
