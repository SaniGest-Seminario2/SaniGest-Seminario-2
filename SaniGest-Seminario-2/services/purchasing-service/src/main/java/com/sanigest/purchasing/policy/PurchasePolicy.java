package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.ExpenseCommand;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchaseLineCommand;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceiptType;
import com.sanigest.purchasing.enums.ReceptionStatus;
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
    static final String POSITIVE = "greaterThan(min=0)";
    static final String NCF_REQUIRED = "requiredForReceiptType";
    static final String PARTIAL_RECEPTION = "partialReception";
    static final String ONLY_CASH = "onlyWithCash";
    static final String WITHHOLD_ON_PAYMENT = "withholdOnPayment";
    static final String NOT_ALLOWED = "fieldNotAllowed";
    static final String SERVICES_OVER_NET = "servicesOverNet";
    static final String OVER_ITBIS = "withholdingOverItbis";

    private PurchasePolicy() {}

    public static void validate(PurchaseCommand c, ValidationErrors errors) {
        required(c.type(), "type", errors);
        required(c.supplierId(), "supplierId", errors);
        required(c.documentDate(), "documentDate", errors);
        required(c.receiptType(), "receiptType", errors);
        required(c.paymentCondition(), "paymentCondition", errors);
        required(c.status(), "status", errors);
        maxLength(c.supplierInvoiceNumber(), 50, "supplierInvoiceNumber", errors);
        maxLength(c.notes(), 1000, "notes", errors);

        if (c.ncf() != null) {
            if (c.receiptType() == ReceiptType.OTRO) {
                errors.reject("ncf", "ncfNotAllowedForOther");
            } else if (!NCF.matcher(c.ncf()).matches()) {
                errors.reject("ncf", "invalidNcf");
            }
        } else if (registered(c) && c.receiptType() != null && c.receiptType() != ReceiptType.OTRO) {
            errors.reject("ncf", NCF_REQUIRED);
        }

        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            required(c.dueDate(), "dueDate", errors);
            if (c.dueDate() != null && c.documentDate() != null && c.dueDate().isBefore(c.documentDate())) {
                errors.reject("dueDate", "dueBeforeDocument");
            }
        } else if (c.paymentCondition() == PaymentCondition.CASH && c.dueDate() != null) {
            errors.reject("dueDate", "notWithCash");
        }
        cashPayment(c, errors);
        if (c.withholding().isEmpty() || (registered(c) && c.paymentCondition() == PaymentCondition.CASH)) {
            WithholdingPolicy.validate(c.withholding(), errors);
        } else {
            errors.reject("withholding", WITHHOLD_ON_PAYMENT);
        }

        if (c.type() == null) return;
        switch (c.type()) {
            case PURCHASE -> {
                required(c.receptionStatus(), "receptionStatus", errors);
                if (c.receptionStatus() == ReceptionStatus.PARTIAL) {
                    errors.reject("receptionStatus", PARTIAL_RECEPTION);
                }
                maxLength(c.warehouse(), 100, "warehouse", errors);
                notAllowed(c.assetCategory(), "assetCategory", errors);
                notAllowed(c.expense(), "expense", errors);
                notAllowed(c.servicesAmount(), "servicesAmount", errors);
                lines(c, errors);
            }
            case ASSET -> {
                required(c.assetCategory(), "assetCategory", errors);
                notAllowed(c.receptionStatus(), "receptionStatus", errors);
                notAllowed(c.warehouse(), "warehouse", errors);
                notAllowed(c.warehouseId(), "warehouseId", errors);
                notAllowed(c.expense(), "expense", errors);
                lines(c, errors);
            }
            case EXPENSE -> {
                notAllowed(c.receptionStatus(), "receptionStatus", errors);
                notAllowed(c.warehouse(), "warehouse", errors);
                notAllowed(c.warehouseId(), "warehouseId", errors);
                notAllowed(c.assetCategory(), "assetCategory", errors);
                if (!c.lines().isEmpty()) errors.reject("lines", NOT_ALLOWED);
                expense(c, errors);
            }
        }
    }

    /** A cash document says how and from where it was paid; a draft can leave it for later. */
    private static void cashPayment(PurchaseCommand c, ValidationErrors errors) {
        var payment = c.cashPayment();
        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            if (payment.method() != null) errors.reject("paymentMethod", ONLY_CASH);
            if (payment.accountId() != null) errors.reject("paymentAccount", ONLY_CASH);
            if (payment.reference() != null) errors.reject("paymentReference", ONLY_CASH);
            return;
        }
        maxLength(payment.reference(), SupplierPaymentPolicy.MAX_REFERENCE, "paymentReference", errors);
        if (c.paymentCondition() == PaymentCondition.CASH && registered(c)) {
            required(payment.method(), "paymentMethod", errors);
            required(payment.accountId(), "paymentAccount", errors);
            if (payment.method() != null && payment.method().requiresReference() && payment.reference() == null) {
                errors.reject("paymentReference", SupplierPaymentPolicy.REFERENCE_REQUIRED);
            }
        }
    }

    private static void lines(PurchaseCommand c, ValidationErrors errors) {
        if (c.lines().isEmpty() || c.lines().size() > MAX_LINES) {
            errors.reject("lines", "linesBetween(min=1|max=" + MAX_LINES + ")");
            return;
        }
        var amounts = new ArrayList<PurchaseCalculator.Amounts>();
        for (int i = 0; i < c.lines().size(); i++) {
            PurchaseLineCommand line = c.lines().get(i);
            String path = "lines[" + i + "].";
            if (c.type() == PurchaseType.PURCHASE) {
                required(line.productId(), path + "productId", errors);
                notAllowed(line.description(), path + "description", errors);
            } else {
                required(line.description(), path + "description", errors);
                maxLength(line.description(), 200, path + "description", errors);
                notAllowed(line.productId(), path + "productId", errors);
            }
            boolean ok = positive(line.quantity(), MAX_QUANTITY_DECIMALS, path + "quantity", errors)
                & cost(c, line.unitCost(), path + "unitCost", errors)
                & percent(line.discountPercent(), HUNDRED, path + "discountPercent", errors)
                & percent(line.itbisRate(), MAX_ITBIS_RATE, path + "itbisRate", errors);
            if (ok) {
                var lineAmounts = PurchaseCalculator.line(line.quantity(), line.unitCost(), line.discountPercent(),
                    line.itbisRate());
                if (lineAmounts.total().compareTo(MAX_AMOUNT) >= 0 || lineAmounts.subtotal().compareTo(MAX_AMOUNT) >= 0) {
                    errors.reject(path + "total", "amountOverMaximum");
                } else {
                    amounts.add(lineAmounts);
                }
            }
        }
        if (amounts.size() < c.lines().size()) return;
        var sum = PurchaseCalculator.sum(amounts);
        if (sum.subtotal().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("lines", "totalOverMaximum");
            return;
        }
        if (c.type() == PurchaseType.ASSET) services(c, sum, errors);
        taxes(c, sum, errors);
    }

    private static void expense(PurchaseCommand c, ValidationErrors errors) {
        ExpenseCommand expense = c.expense();
        if (expense == null) {
            errors.reject("expense", REQUIRED);
            return;
        }
        required(expense.category(), "expense.category", errors);
        required(expense.concept(), "expense.concept", errors);
        maxLength(expense.concept(), 200, "expense.concept", errors);
        boolean ok = cost(c, expense.amount(), "expense.amount", errors)
            & percent(expense.itbisRate(), MAX_ITBIS_RATE, "expense.itbisRate", errors);
        if (!ok) return;
        var amounts = PurchaseCalculator.expense(expense.amount(), expense.itbisRate());
        if (amounts.total().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("expense.amount", "amountOverMaximum");
        } else {
            services(c, amounts, errors);
            taxes(c, amounts, errors);
        }
    }

    /** Amounts of the document: it is only checked that they fit in its ITBIS and in its total. */
    private static void taxes(PurchaseCommand c, PurchaseCalculator.Amounts amounts, ValidationErrors errors) {
        var t = c.taxes();
        boolean ok = money(t.selectiveTax(), "taxes.selectiveTax", errors)
            & money(t.otherTaxes(), "taxes.otherTaxes", errors)
            & money(t.legalTip(), "taxes.legalTip", errors)
            & money(t.itbisToCost(), "taxes.itbisToCost", errors)
            & money(t.itbisProportional(), "taxes.itbisProportional", errors);
        if (!ok) return;
        if (amounts.total().add(t.added()).compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("taxes", "totalOverMaximum");
        }
        if (t.itbisToCost().add(t.itbisProportional()).compareTo(amounts.itbis()) > 0) {
            errors.reject(t.itbisToCost().signum() > 0 ? "taxes.itbisToCost" : "taxes.itbisProportional", OVER_ITBIS);
        }
    }

    /** What is services is part of the amount without ITBIS. */
    private static void services(PurchaseCommand c, PurchaseCalculator.Amounts amounts, ValidationErrors errors) {
        if (c.servicesAmount() == null || !money(c.servicesAmount(), "servicesAmount", errors)) return;
        if (c.servicesAmount().compareTo(amounts.subtotal().subtract(amounts.discount())) > 0) {
            errors.reject("servicesAmount", SERVICES_OVER_NET);
        }
    }

    static boolean positive(BigDecimal value, int decimals, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() <= 0) return reject(field, POSITIVE, errors);
        if (value.stripTrailingZeros().scale() > decimals) {
            return reject(field, "maxDecimals(max=" + decimals + ")", errors);
        }
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean registered(PurchaseCommand c) {
        return c.status() == PurchaseStatus.REGISTERED;
    }

    /** Unit cost or the expense's amount: 0 is only accepted in a draft (a bonus item carries a 100 % discount). */
    private static boolean cost(PurchaseCommand c, BigDecimal value, String field, ValidationErrors errors) {
        if (value != null && value.signum() == 0 && registered(c)) return reject(field, POSITIVE, errors);
        return money(value, field, errors);
    }

    static boolean money(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0) return reject(field, "notNegative", errors);
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "overMaximum", errors);
        return true;
    }

    private static boolean percent(BigDecimal value, BigDecimal max, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0 || value.compareTo(max) > 0) {
            return reject(field, "between(min=0|max=" + max + ")", errors);
        }
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "maxDecimals(max=2)", errors);
        return true;
    }

    private static boolean required(Object value, String field, ValidationErrors errors) {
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
