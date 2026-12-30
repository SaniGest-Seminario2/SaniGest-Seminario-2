package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * What a month's IT-1 takes from the purchases and the payments.
 *
 * @param toCost  ITBIS taken to cost; {@code deductible} does not include {@code proportional}
 * @param leftOut ITBIS creditable in advance from the 606 rows the DGII would reject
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

    /** ITBIS withheld from suppliers, by box ({@code WithheldIt1} in tax_report.proto). */
    public record Withheld(BigDecimal individuals, BigDecimal companiesFull, BigDecimal companiesPartial, BigDecimal simplified18,
        BigDecimal simplified16, BigDecimal informal18, BigDecimal informal16) {}

    /** No amounts. */
    @Override
    public String toString() {
        return "PurchasesIt1[month=" + month + "]";
    }
}
