package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Business rules of a purchase, expense or asset. A registered one also requires the NCF (except with OTRO) and costs or an amount
 * greater than 0: a draft can be saved without them. Without state or dependencies: it accumulates the errors in {@link ValidationErrors} with paths like {@code lines[0].quantity} or
 * {@code expense.amount}.
 * The gRPC mapper already recorded the values it could not parse (they arrive as {@code null}); here only the
 * absence of those without a previous error is reported ({@code reject} does not replace an existing one).
 */
public final class PurchasePolicy {

    public static final int MAX_LINES = 200;
    public static final int MAX_QUANTITY_DECIMALS = 4;
    /** Limit of the {@code numeric(18,2)} columns: 16 integer digits. */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000000");
    /** DGII NCF: series B + type (2) + sequence (8), or e-CF: E + type (2) + sequence (10). */
    static final Pattern NCF = Pattern.compile("^(?:B\\d{2}\\d{8}|E\\d{2}\\d{10})$");
    static final BigDecimal HUNDRED = new BigDecimal("100");
    /**
     * General ITBIS rate: no invoice charges more. It is not limited to 18, 16 and 0 as in sales: a supplier's invoice
     * may carry the ITBIS on a part of the amount (construction, for example) and the effective rate is another one.
     */
    static final BigDecimal MAX_ITBIS_RATE = new BigDecimal("18");

    static final String REQUIRED = "required";
    public static final String POSITIVE = "greaterThan(min=0)";
    static final String NCF_REQUIRED = "requiredForReceiptType";
    static final String PARTIAL_RECEPTION = "partialReception";
    static final String ONLY_CASH = "onlyWithCash";
    static final String WITHHOLD_ON_PAYMENT = "withholdOnPayment";
    static final String NOT_ALLOWED = "fieldNotAllowed";
    static final String SERVICES_OVER_NET = "servicesOverNet";
    static final String OVER_ITBIS = "withholdingOverItbis";

    private PurchasePolicy() {}

    public static void validate(PurchaseCommand command, ValidationErrors errors) {
        validateRequired(command.type(), "type", errors);
        validateRequired(command.supplierId(), "supplierId", errors);
        validateRequired(command.documentDate(), "documentDate", errors);
        validateRequired(command.receiptType(), "receiptType", errors);
        validateRequired(command.paymentCondition(), "paymentCondition", errors);
        validateRequired(command.status(), "status", errors);
        maxLength(command.supplierInvoiceNumber(), 50, "supplierInvoiceNumber", errors);
        maxLength(command.notes(), 1000, "notes", errors);

        if (command.ncf() != null) {
            if (command.receiptType() == ReceiptType.OTRO) {
                errors.reject("ncf", "ncfNotAllowedForOther");
            } else if (!NCF.matcher(command.ncf()).matches()) {
                errors.reject("ncf", "invalidNcf");
            }
        } else if (isRegistered(command) && command.receiptType() != null
            && command.receiptType() != ReceiptType.OTRO) {
            errors.reject("ncf", NCF_REQUIRED);
        }

        if (command.paymentCondition() == PaymentCondition.CREDIT) {
            validateRequired(command.dueDate(), "dueDate", errors);
            if (command.dueDate() != null && command.documentDate() != null && command.dueDate()
                .isBefore(command.documentDate())) {
                errors.reject("dueDate", "dueBeforeDocument");
            }
        } else if (command.paymentCondition() == PaymentCondition.CASH && command.dueDate() != null) {
            errors.reject("dueDate", "notWithCash");
        }
        cashPayment(command, errors);
        if (command.withholding().isEmpty()
            || (isRegistered(command) && command.paymentCondition() == PaymentCondition.CASH)) {
            WithholdingPolicy.validate(command.withholding(), errors);
        } else {
            errors.reject("withholding", WITHHOLD_ON_PAYMENT);
        }

        if (command.type() == null) return;
        switch (command.type()) {
            case PURCHASE -> {
                validateRequired(command.receptionStatus(), "receptionStatus", errors);
                if (command.receptionStatus() == ReceptionStatus.PARTIAL) {
                    errors.reject("receptionStatus", PARTIAL_RECEPTION);
                }
                maxLength(command.warehouse(), 100, "warehouse", errors);
                notAllowed(command.assetCategory(), "assetCategory", errors);
                notAllowed(command.expense(), "expense", errors);
                notAllowed(command.servicesAmount(), "servicesAmount", errors);
                validateLines(command, errors);
            }
            case ASSET -> {
                validateRequired(command.assetCategory(), "assetCategory", errors);
                notAllowed(command.receptionStatus(), "receptionStatus", errors);
                notAllowed(command.warehouse(), "warehouse", errors);
                notAllowed(command.warehouseId(), "warehouseId", errors);
                notAllowed(command.expense(), "expense", errors);
                validateLines(command, errors);
            }
            case EXPENSE -> {
                notAllowed(command.receptionStatus(), "receptionStatus", errors);
                notAllowed(command.warehouse(), "warehouse", errors);
                notAllowed(command.warehouseId(), "warehouseId", errors);
                notAllowed(command.assetCategory(), "assetCategory", errors);
                if (!command.lines().isEmpty()) errors.reject("lines", NOT_ALLOWED);
                validateExpense(command, errors);
            }
        }
    }

    /** A cash document says how and from where it was paid; a draft can leave it for later. */
    private static void cashPayment(PurchaseCommand command, ValidationErrors errors) {
        var payment = command.cashPayment();
        if (command.paymentCondition() == PaymentCondition.CREDIT) {
            if (payment.method() != null) errors.reject("paymentMethod", ONLY_CASH);
            if (payment.accountId() != null) errors.reject("paymentAccount", ONLY_CASH);
            if (payment.reference() != null) errors.reject("paymentReference", ONLY_CASH);
            return;
        }
        maxLength(payment.reference(), SupplierPaymentPolicy.MAX_REFERENCE, "paymentReference", errors);
        if (command.paymentCondition() == PaymentCondition.CASH && isRegistered(command)) {
            validateRequired(payment.method(), "paymentMethod", errors);
            validateRequired(payment.accountId(), "paymentAccount", errors);
            if (payment.method() != null && payment.method().requiresReference() && payment.reference() == null) {
                errors.reject("paymentReference", SupplierPaymentPolicy.REFERENCE_REQUIRED);
            }
        }
    }

    private static void validateLines(PurchaseCommand command, ValidationErrors errors) {
        if (command.lines().isEmpty() || command.lines().size() > MAX_LINES) {
            errors.reject("lines", "linesBetween(min=1|max=" + MAX_LINES + ")");
            return;
        }
        var amounts = new ArrayList<PurchaseCalculator.Amounts>();
        for (int i = 0; i < command.lines().size(); i++) {
            PurchaseLineCommand line = command.lines().get(i);
            String path = "lines[" + i + "].";
            if (command.type() == PurchaseType.PURCHASE) {
                validateRequired(line.productId(), path + "productId", errors);
                notAllowed(line.description(), path + "description", errors);
            } else {
                validateRequired(line.description(), path + "description", errors);
                maxLength(line.description(), 200, path + "description", errors);
                notAllowed(line.productId(), path + "productId", errors);
                notAllowed(line.unit(), path + "unit", errors);
            }
            boolean valid = validatePositive(line.quantity(), MAX_QUANTITY_DECIMALS, path + "quantity", errors)
                & validateCost(command, line.unitCost(), path + "unitCost", errors)
                & validatePercent(line.discountPercent(), HUNDRED, path + "discountPercent", errors)
                & validatePercent(line.itbisRate(), MAX_ITBIS_RATE, path + "itbisRate", errors);
            if (valid) {
                var lineAmounts = PurchaseCalculator.calculateLine(line.quantity(), line.unitCost(),
                    line.discountPercent(),
                    line.itbisRate());
                if (lineAmounts.total().compareTo(MAX_AMOUNT) >= 0 || lineAmounts.subtotal().compareTo(MAX_AMOUNT) >= 0) {
                    errors.reject(path + "total", "amountOverMaximum");
                } else {
                    amounts.add(lineAmounts);
                }
            }
        }
        if (amounts.size() < command.lines().size()) return;
        var sum = PurchaseCalculator.sum(amounts);
        if (sum.subtotal().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("lines", "totalOverMaximum");
            return;
        }
        if (command.type() == PurchaseType.ASSET) validateServices(command, sum, errors);
        validateTaxes(command, sum, errors);
    }

    private static void validateExpense(PurchaseCommand command, ValidationErrors errors) {
        ExpenseCommand expense = command.expense();
        if (expense == null) {
            errors.reject("expense", REQUIRED);
            return;
        }
        validateRequired(expense.category(), "expense.category", errors);
        validateRequired(expense.concept(), "expense.concept", errors);
        maxLength(expense.concept(), 200, "expense.concept", errors);
        boolean valid = validateCost(command, expense.amount(), "expense.amount", errors)
            & validatePercent(expense.itbisRate(), MAX_ITBIS_RATE, "expense.itbisRate", errors);
        if (!valid) return;
        var amounts = PurchaseCalculator.calculateExpense(expense.amount(), expense.itbisRate());
        if (amounts.total().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("expense.amount", "amountOverMaximum");
        } else {
            validateServices(command, amounts, errors);
            validateTaxes(command, amounts, errors);
        }
    }

    /** Amounts of the document: it is only checked that they fit in its ITBIS and in its total. */
    private static void validateTaxes(PurchaseCommand command, PurchaseCalculator.Amounts amounts,
        ValidationErrors errors) {
        var purchaseTaxes = command.taxes();
        boolean valid = validateMoney(purchaseTaxes.selectiveTax(), "taxes.selectiveTax", errors)
            & validateMoney(purchaseTaxes.otherTaxes(), "taxes.otherTaxes", errors)
            & validateMoney(purchaseTaxes.legalTip(), "taxes.legalTip", errors)
            & validateMoney(purchaseTaxes.itbisToCost(), "taxes.itbisToCost", errors)
            & validateMoney(purchaseTaxes.itbisProportional(), "taxes.itbisProportional", errors);
        if (!valid) return;
        if (amounts.total().add(purchaseTaxes.added()).compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("taxes", "totalOverMaximum");
        }
        if (purchaseTaxes.itbisToCost().add(purchaseTaxes.itbisProportional()).compareTo(amounts.itbis()) > 0) {
            errors.reject(purchaseTaxes.itbisToCost().signum() > 0 ? "taxes.itbisToCost" : "taxes.itbisProportional",
                OVER_ITBIS);
        }
    }

    /** What is services is part of the amount without ITBIS. */
    private static void validateServices(PurchaseCommand command, PurchaseCalculator.Amounts amounts,
        ValidationErrors errors) {
        if (command.servicesAmount() == null
            || !validateMoney(command.servicesAmount(), "servicesAmount", errors)) return;
        if (command.servicesAmount().compareTo(amounts.subtotal().subtract(amounts.discount())) > 0) {
            errors.reject("servicesAmount", SERVICES_OVER_NET);
        }
    }

    static boolean validatePositive(BigDecimal value, int decimals, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() <= 0) return reject(field, POSITIVE, errors);
        if (value.stripTrailingZeros().scale() > decimals) {
            return reject(field, "maxDecimals(max=" + decimals + ")", errors);
        }
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean isRegistered(PurchaseCommand command) {
        return command.status() == PurchaseStatus.REGISTERED;
    }

    /** Unit cost or the expense's amount: 0 is only accepted in a draft (a bonus item carries a 100 % discount). */
    private static boolean validateCost(PurchaseCommand command, BigDecimal value, String field,
        ValidationErrors errors) {
        if (value != null && value.signum() == 0 && isRegistered(command)) return reject(field, POSITIVE, errors);
        return validateMoney(value, field, errors);
    }

    static boolean validateMoney(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() < 0) return reject(field, "notNegative", errors);
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean validatePercent(BigDecimal value, BigDecimal max, String field, ValidationErrors errors) {
        if (value == null) return validateRequired(null, field, errors);
        if (value.signum() < 0 || value.compareTo(max) > 0) {
            return reject(field, "between(min=0|max=" + max + ")", errors);
        }
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        return true;
    }

    private static boolean validateRequired(Object value, String field, ValidationErrors errors) {
        if (value == null) {
            errors.reject(field, REQUIRED);
            return false;
        }
        return true;
    }

    private static void notAllowed(Object value, String field, ValidationErrors errors) {
        if (value != null) errors.reject(field, NOT_ALLOWED);
    }

    private static void maxLength(String value, int max, String field, ValidationErrors errors) {
        if (value != null && value.length() > max) {
            errors.reject(field, "maxCharacters(max=" + max + ")");
        }
    }

    private static boolean reject(String field, String message, ValidationErrors errors) {
        errors.reject(field, message);
        return false;
    }
}
