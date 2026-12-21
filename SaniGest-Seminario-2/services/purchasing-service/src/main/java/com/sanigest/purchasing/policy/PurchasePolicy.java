package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.ExpenseCommand;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchaseLineCommand;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceiptType;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Reglas de negocio de una compra, gasto o activo, iguales para borradores y registros. Sin estado ni dependencias:
 * acumula los errores en {@link ValidationErrors} con rutas como {@code lines[0].quantity} o {@code expense.amount}.
 * El mapper gRPC ya registró los valores que no pudo interpretar (llegan como {@code null}); aquí solo se informa la
 * ausencia de los que no tienen error previo ({@code reject} no reemplaza uno existente).
 */
public final class PurchasePolicy {

    public static final int MAX_LINES = 200;
    public static final int MAX_QUANTITY_DECIMALS = 4;
    /** Límite de las columnas {@code numeric(18,2)}: 16 dígitos enteros. */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000000");
    /** NCF de la DGII: serie B + tipo (2) + secuencia (8), o e-CF: E + tipo (2) + secuencia (10). */
    static final Pattern NCF = Pattern.compile("^(?:B\\d{2}\\d{8}|E\\d{2}\\d{10})$");
    static final BigDecimal HUNDRED = new BigDecimal("100");

    static final String REQUIRED = "Es obligatorio";
    static final String NOT_ALLOWED = "campo no permitido";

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
                errors.reject("ncf", "No se admite con el comprobante OTRO");
            } else if (!NCF.matcher(c.ncf()).matches()) {
                errors.reject("ncf", "Formato inválido: B + 10 dígitos o E + 12 dígitos");
            }
        }

        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            required(c.dueDate(), "dueDate", errors);
            if (c.dueDate() != null && c.documentDate() != null && c.dueDate().isBefore(c.documentDate())) {
                errors.reject("dueDate", "Debe ser igual o posterior a documentDate");
            }
        } else if (c.paymentCondition() == PaymentCondition.CASH && c.dueDate() != null) {
            errors.reject("dueDate", "No se admite con pago de contado");
        }

        if (c.type() == null) return;
        switch (c.type()) {
            case PURCHASE -> {
                required(c.receptionStatus(), "receptionStatus", errors);
                maxLength(c.warehouse(), 100, "warehouse", errors);
                notAllowed(c.assetCategory(), "assetCategory", errors);
                notAllowed(c.expense(), "expense", errors);
                lines(c, errors);
            }
            case ASSET -> {
                required(c.assetCategory(), "assetCategory", errors);
                notAllowed(c.receptionStatus(), "receptionStatus", errors);
                notAllowed(c.warehouse(), "warehouse", errors);
                notAllowed(c.expense(), "expense", errors);
                lines(c, errors);
            }
            case EXPENSE -> {
                notAllowed(c.receptionStatus(), "receptionStatus", errors);
                notAllowed(c.warehouse(), "warehouse", errors);
                notAllowed(c.assetCategory(), "assetCategory", errors);
                if (!c.lines().isEmpty()) errors.reject("lines", NOT_ALLOWED);
                expense(c.expense(), errors);
            }
        }
    }

    private static void lines(PurchaseCommand c, ValidationErrors errors) {
        if (c.lines().isEmpty() || c.lines().size() > MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + MAX_LINES + " líneas");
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
                & money(line.unitCost(), path + "unitCost", errors)
                & percent(line.discountPercent(), path + "discountPercent", errors)
                & percent(line.itbisRate(), path + "itbisRate", errors);
            if (ok) {
                var lineAmounts = PurchaseCalculator.line(line.quantity(), line.unitCost(), line.discountPercent(),
                    line.itbisRate());
                if (lineAmounts.total().compareTo(MAX_AMOUNT) >= 0 || lineAmounts.subtotal().compareTo(MAX_AMOUNT) >= 0) {
                    errors.reject(path + "total", "El importe excede el máximo permitido");
                } else {
                    amounts.add(lineAmounts);
                }
            }
        }
        if (amounts.size() == c.lines().size()
                && PurchaseCalculator.sum(amounts).subtotal().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("lines", "El total excede el máximo permitido");
        }
    }

    private static void expense(ExpenseCommand expense, ValidationErrors errors) {
        if (expense == null) {
            errors.reject("expense", REQUIRED);
            return;
        }
        required(expense.category(), "expense.category", errors);
        required(expense.concept(), "expense.concept", errors);
        maxLength(expense.concept(), 200, "expense.concept", errors);
        boolean ok = money(expense.amount(), "expense.amount", errors)
            & percent(expense.itbisRate(), "expense.itbisRate", errors);
        if (ok && PurchaseCalculator.expense(expense.amount(), expense.itbisRate()).total().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("expense.amount", "El importe excede el máximo permitido");
        }
    }

    private static boolean positive(BigDecimal value, int decimals, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() <= 0) return reject(field, "Debe ser mayor que 0", errors);
        if (value.stripTrailingZeros().scale() > decimals) {
            return reject(field, "Debe tener como máximo " + decimals + " decimales", errors);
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
            errors.reject(field, "Debe tener como máximo " + max + " caracteres");
        }
    }

    private static boolean reject(String field, String message, ValidationErrors errors) {
        errors.reject(field, message);
        return false;
    }
}
