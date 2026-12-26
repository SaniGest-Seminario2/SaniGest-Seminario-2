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
 * Reglas de negocio de una compra, gasto o activo. Un registro exige además el NCF (salvo con OTRO) y costos o importe
 * mayores que 0: un borrador puede guardarse sin ellos. Sin estado ni dependencias: acumula los errores en {@link ValidationErrors} con rutas como {@code lines[0].quantity} o {@code expense.amount}.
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
    /**
     * Tasa general del ITBIS: ninguna factura cobra más. No se limita a 18, 16 y 0 como en las ventas: la factura de un
     * proveedor puede traer el ITBIS sobre una parte del importe (construcción, por ejemplo) y la tasa efectiva es otra.
     */
    static final BigDecimal MAX_ITBIS_RATE = new BigDecimal("18");

    static final String REQUIRED = "Es obligatorio";
    static final String POSITIVE = "Debe ser mayor que 0";
    static final String NCF_REQUIRED = "Es obligatorio con este tipo de comprobante";
    static final String PARTIAL_RECEPTION = "Regístrala pendiente y anota lo recibido en Recepciones";
    static final String ONLY_CASH = "Solo se admite con pago de contado";
    static final String WITHHOLD_ON_PAYMENT = "Solo al registrar de contado; a crédito se retiene en cada pago";
    static final String NOT_ALLOWED = "campo no permitido";
    static final String SERVICES_OVER_NET = "No puede superar el importe sin ITBIS";
    static final String OVER_ITBIS = "No puede superar el ITBIS facturado";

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
        } else if (registered(c) && c.receiptType() != null && c.receiptType() != ReceiptType.OTRO) {
            errors.reject("ncf", NCF_REQUIRED);
        }

        if (c.paymentCondition() == PaymentCondition.CREDIT) {
            required(c.dueDate(), "dueDate", errors);
            if (c.dueDate() != null && c.documentDate() != null && c.dueDate().isBefore(c.documentDate())) {
                errors.reject("dueDate", "Debe ser igual o posterior a documentDate");
            }
        } else if (c.paymentCondition() == PaymentCondition.CASH && c.dueDate() != null) {
            errors.reject("dueDate", "No se admite con pago de contado");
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
                notAllowed(c.expense(), "expense", errors);
                lines(c, errors);
            }
            case EXPENSE -> {
                notAllowed(c.receptionStatus(), "receptionStatus", errors);
                notAllowed(c.warehouse(), "warehouse", errors);
                notAllowed(c.assetCategory(), "assetCategory", errors);
                if (!c.lines().isEmpty()) errors.reject("lines", NOT_ALLOWED);
                expense(c, errors);
            }
        }
    }

    /** Un registro de contado dice cómo y de dónde se pagó; un borrador puede dejarlo para después. */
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
                & cost(c, line.unitCost(), path + "unitCost", errors)
                & percent(line.discountPercent(), HUNDRED, path + "discountPercent", errors)
                & percent(line.itbisRate(), MAX_ITBIS_RATE, path + "itbisRate", errors);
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
        if (amounts.size() < c.lines().size()) return;
        var sum = PurchaseCalculator.sum(amounts);
        if (sum.subtotal().compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("lines", "El total excede el máximo permitido");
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
            errors.reject("expense.amount", "El importe excede el máximo permitido");
        } else {
            services(c, amounts, errors);
            taxes(c, amounts, errors);
        }
    }

    /** Importes del documento: solo se comprueba que quepan en su ITBIS y en su total. */
    private static void taxes(PurchaseCommand c, PurchaseCalculator.Amounts amounts, ValidationErrors errors) {
        var t = c.taxes();
        boolean ok = money(t.selectiveTax(), "taxes.selectiveTax", errors)
            & money(t.otherTaxes(), "taxes.otherTaxes", errors)
            & money(t.legalTip(), "taxes.legalTip", errors)
            & money(t.itbisToCost(), "taxes.itbisToCost", errors)
            & money(t.itbisProportional(), "taxes.itbisProportional", errors);
        if (!ok) return;
        if (amounts.total().add(t.added()).compareTo(MAX_AMOUNT) >= 0) {
            errors.reject("taxes", "El total excede el máximo permitido");
        }
        if (t.itbisToCost().add(t.itbisProportional()).compareTo(amounts.itbis()) > 0) {
            errors.reject(t.itbisToCost().signum() > 0 ? "taxes.itbisToCost" : "taxes.itbisProportional", OVER_ITBIS);
        }
    }

    /** Lo que son servicios es parte del importe sin ITBIS. */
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
            return reject(field, "Debe tener como máximo " + decimals + " decimales", errors);
        }
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "Excede el máximo permitido", errors);
        return true;
    }

    private static boolean registered(PurchaseCommand c) {
        return c.status() == PurchaseStatus.REGISTERED;
    }

    /** Costo unitario o importe del gasto: 0 solo se admite en un borrador (una bonificación lleva 100 % de descuento). */
    private static boolean cost(PurchaseCommand c, BigDecimal value, String field, ValidationErrors errors) {
        if (value != null && value.signum() == 0 && registered(c)) return reject(field, POSITIVE, errors);
        return money(value, field, errors);
    }

    static boolean money(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0) return reject(field, "No puede ser negativo", errors);
        if (value.stripTrailingZeros().scale() > 2) return reject(field, "Debe tener como máximo 2 decimales", errors);
        if (value.compareTo(MAX_AMOUNT) >= 0) return reject(field, "Excede el máximo permitido", errors);
        return true;
    }

    private static boolean percent(BigDecimal value, BigDecimal max, String field, ValidationErrors errors) {
        if (value == null) return required(null, field, errors);
        if (value.signum() < 0 || value.compareTo(max) > 0) {
            return reject(field, "Debe estar entre 0 y " + max, errors);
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
