package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * Lo que el IT-1 de un mes toma de las compras y los pagos.
 *
 * @param toCost  ITBIS llevado al costo; {@code deductible} no incluye {@code proportional}
 * @param leftOut ITBIS por adelantar de las filas del 606 que la DGII rechazaría
 */
public record PurchasesIt1(YearMonth month, Split toCost, Split deductible, Split proportional, BigDecimal leftOut, int drafts,
    Withheld withheld) {

    public record Split(BigDecimal goods, BigDecimal services) {

        public Split plus(Split o) {
            return new Split(goods.add(o.goods), services.add(o.services));
        }

        public Split minus(Split o) {
            return new Split(goods.subtract(o.goods), services.subtract(o.services));
        }
    }

    /** ITBIS retenido a proveedores, por casilla ({@code WithheldIt1} en tax_report.proto). */
    public record Withheld(BigDecimal individuals, BigDecimal companiesFull, BigDecimal companiesPartial, BigDecimal simplified18,
        BigDecimal simplified16, BigDecimal informal18, BigDecimal informal16) {}

    /** Sin importes. */
    @Override
    public String toString() {
        return "PurchasesIt1[month=" + month + "]";
    }
}
