package com.sanigest.billing.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Importes de facturas en aritmética decimal exacta. Redondeo HALF_UP a 2 decimales <b>por línea</b>; los totales son
 * la suma de los importes ya redondeados (la misma regla que compras y que la vista previa del frontend,
 * {@code src/shared/lib/decimal.ts}):
 * <pre>
 * subtotal  = round2(cantidad × precio)
 * descuento = round2(subtotal × %descuento / 100)
 * itbis     = round2((subtotal − descuento) × tasa / 100)
 * total     = subtotal − descuento + itbis
 * </pre>
 */
public final class InvoiceCalculator {

    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private InvoiceCalculator() {}

    public record Amounts(BigDecimal subtotal, BigDecimal discount, BigDecimal itbis, BigDecimal total) {

        public static final Amounts NONE = new Amounts(ZERO, ZERO, ZERO, ZERO);

        Amounts plus(Amounts other) {
            return new Amounts(subtotal.add(other.subtotal), discount.add(other.discount), itbis.add(other.itbis),
                total.add(other.total));
        }
    }

    public static Amounts line(BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate) {
        BigDecimal subtotal = round2(quantity.multiply(unitPrice));
        BigDecimal discount = round2(percent(subtotal, discountPercent));
        BigDecimal itbis = round2(percent(subtotal.subtract(discount), itbisRate));
        return new Amounts(subtotal, discount, itbis, subtotal.subtract(discount).add(itbis));
    }

    public static Amounts sum(List<Amounts> amounts) {
        return amounts.stream().reduce(Amounts.NONE, Amounts::plus);
    }

    /** División exacta entre 100: mover el punto decimal no redondea. */
    private static BigDecimal percent(BigDecimal value, BigDecimal rate) {
        return value.multiply(rate).movePointLeft(2);
    }

    public static BigDecimal round2(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
