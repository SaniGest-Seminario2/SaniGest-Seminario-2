package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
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

    static final String REQUIRED = "required";
    static final String DUE_DATE_CASH = "onlyWithCredit";
    static final String ONLY_CASH = "onlyWithCash";
    static final String ITBIS_RATE = "itbisRate";
    static final String TAXES_WITHOUT_NET = "taxesWithoutNet";
    static final String TOTAL_TOO_LARGE = "totalOverMaximum";
    static final String SPECIAL_REGIME_RATE = "specialRegimeRate";
    static final String EXEMPT_RATE = "exemptLineRate";

    private InvoicePolicy() {}

    public static void validate(InvoiceCommand command, ValidationErrors errors) {
        validateRequired(command.customerId(), "customerId", errors);
        validateRequired(command.receiptType(), "receiptType", errors);
        validateRequired(command.paymentCondition(), "paymentCondition", errors);
        validateRequired(command.issueDate(), "issueDate", errors);
        validateRequired(command.status(), "status", errors);
        validateNotes(command.notes(), errors);

        if (command.paymentCondition() == PaymentCondition.CREDIT) {
            validateRequired(command.dueDate(), "dueDate", errors);
            if (command.dueDate() != null && command.issueDate() != null && command.dueDate()
                .isBefore(command.issueDate())) {
                errors.reject("dueDate", "dueBeforeIssue");
            }
        } else if (command.paymentCondition() == PaymentCondition.CASH && command.dueDate() != null) {
            errors.reject("dueDate", DUE_DATE_CASH);
        }
        cashPayment(command, errors);

        var amounts = validateLines(command.lines(), errors);
        if (amounts != null
            && command.receiptType() == InvoiceReceiptType.REGIMEN_ESPECIAL) withoutItbis(command.lines(), errors);
        if (amounts != null) validateTaxes(command, amounts, errors);
    }

    private static void withoutItbis(List<InvoiceLineCommand> lines, ValidationErrors errors) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).itbisRate().signum() != 0) errors.reject("lines[" + i + "].itbisRate", SPECIAL_REGIME_RATE);
        }
    }

    /** Whoever invoices enters them: SaniGest does not calculate which items they apply to. */
    private static void validateTaxes(InvoiceCommand command, InvoiceCalculator.Amounts amounts,
        ValidationErrors errors) {
        var saleTaxes = command.taxes();
        boolean valid = validateMoney(saleTaxes.selectiveTax(), "taxes.selectiveTax", errors)
            & validateMoney(saleTaxes.otherTaxes(), "taxes.otherTaxes", errors)
            & validateMoney(saleTaxes.legalTip(), "taxes.legalTip", errors);
        if (!valid || saleTaxes.added().signum() == 0) return;
        if (amounts.subtotal().compareTo(amounts.discount()) == 0) {
            // A credit note splits them according to the amount: without it they could not be credited.
            errors.reject("taxes", TAXES_WITHOUT_NET);
        } else if (amounts.total().add(saleTaxes.added()).compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("taxes", TOTAL_TOO_LARGE);
        }
    }

    static void validateNotes(String notes, ValidationErrors errors) {
        if (notes != null && notes.length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
    }

    /** An issued cash one says how and where it was collected; a draft can leave it for later. */
    private static void cashPayment(InvoiceCommand command, ValidationErrors errors) {
        var payment = command.cashPayment();
        if (command.paymentCondition() == PaymentCondition.CREDIT) {
            if (payment.method() != null) errors.reject("paymentMethod", ONLY_CASH);
            if (payment.accountId() != null) errors.reject("paymentAccount", ONLY_CASH);
            if (payment.reference() != null) errors.reject("paymentReference", ONLY_CASH);
            return;
        }
        if (payment.reference() != null && payment.reference().length() > PaymentPolicy.MAX_REFERENCE) {
            errors.reject("paymentReference", "maxCharacters(max=" + PaymentPolicy.MAX_REFERENCE + ")");
        }
        if (command.paymentCondition() == PaymentCondition.CASH && command.status() == InvoiceStatus.ISSUED) {
            validateRequired(payment.method(), "paymentMethod", errors);
            validateRequired(payment.accountId(), "paymentAccount", errors);
            if (payment.method() != null && payment.method().requiresReference() && payment.reference() == null) {
                errors.reject("paymentReference", PaymentPolicy.REFERENCE_REQUIRED);
            }
        }
    }

    /** @return the sum of the lines; {@code null} if any is not valid */
    static InvoiceCalculator.Amounts validateLines(List<InvoiceLineCommand> lines, ValidationErrors errors) {
        if (lines.isEmpty() || lines.size() > MAX_LINES) {
            errors.reject("lines", "linesBetween(min=1|max=" + MAX_LINES + ")");
            return null;
        }
        var amounts = new ArrayList<InvoiceCalculator.Amounts>();
        for (int i = 0; i < lines.size(); i++) {
            InvoiceLineCommand line = lines.get(i);
            String path = "lines[" + i + "].";
            validateRequired(line.productId(), path + "productId", errors);
            boolean valid = validatePositive(line.quantity(), path + "quantity", errors)
                & validateMoney(line.unitPrice(), path + "unitPrice", errors)
                & validatePercent(line.discountPercent(), path + "discountPercent", errors)
                & itbisRate(line.itbisRate(), path + "itbisRate", errors);
            if (valid && line.itbisExempt() && line.itbisRate().signum() != 0) {
                errors.reject(path + "itbisRate", EXEMPT_RATE);
                valid = false;
            }
            if (valid) {
                var lineAmounts = InvoiceCalculator.calculateLine(line.quantity(), line.unitPrice(),
                    line.discountPercent(),
                    line.itbisRate());
                if (lineAmounts.total().compareTo(MAX_AMOUNT) >= 0
                        || lineAmounts.subtotal().compareTo(MAX_AMOUNT) >= 0) {
                    errors.reject(path + "total", "amountOverMaximum");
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

    static boolean validatePositive(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() <= 0) return reject(field, "greaterThan(min=0)", errors);
        if (value.stripTrailingZeros().scale() > MAX_QUANTITY_DECIMALS) {
            return reject(field, "maxDecimals(max=" + MAX_QUANTITY_DECIMALS + ")", errors);
        }
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean validateMoney(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() < 0) return reject(field, "notNegative", errors);
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean validatePercent(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() < 0 || value.compareTo(HUNDRED) > 0) {
            return reject(field, "between(min=0|max=100)", errors);
        }
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        return true;
    }

    private static boolean itbisRate(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        return TaxRules.isItbisRate(value) || reject(field, ITBIS_RATE, errors);
    }

    private static boolean validateRequired(Object value, String field, ValidationErrors errors) {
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
