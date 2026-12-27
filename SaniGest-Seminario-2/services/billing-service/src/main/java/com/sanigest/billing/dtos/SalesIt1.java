package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.enums.IncomeType;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;

/**
 * Lo que el IT-1 de un mes toma de las ventas, con e-CF. Bases sin impuestos, menos las notas de crédito de hasta 30 días.
 *
 * @param creditNotes     todas las del mes
 * @param lateCreditNotes las de más de 30 días: el IT-1 las suma de vuelta
 * @param paymentForms    ventas con impuestos, sin restar notas
 * @param draft           {@code null} si no se ha guardado
 * @param carriedCredit   saldo a favor del borrador del mes anterior; {@code null} si no hay
 */
public record SalesIt1(YearMonth month, Counted fiscalCredit, Counted consumer, Counted specialRegime, Counted government,
    Counted creditNotes, Counted lateCreditNotes, Report607.PaymentForms paymentForms, Map<IncomeType, BigDecimal> income, Bases bases, BigDecimal itbisWithheld, int drafts,
    It1Draft draft, BigDecimal carriedCredit) {

    public record Counted(int count, BigDecimal amount) {

        public static final Counted NONE = new Counted(0, BigDecimal.ZERO);

        public Counted plus(Counted o) {
            return new Counted(count + o.count, amount.add(o.amount));
        }
    }

    /**
     * {@code taxed18} no incluye {@code assetSales}, los activos depreciables vendidos al 18 %. {@code byDestination}: lo gravado
     * que se vendió sin ITBIS a un régimen especial; no está en {@code exempt}.
     */
    public record Bases(BigDecimal taxed18, BigDecimal taxed16, BigDecimal assetSales, BigDecimal exempt,
        BigDecimal byDestination, boolean mostlyServices, BigDecimal itbis) {}

    /** Sin importes. */
    @Override
    public String toString() {
        return "SalesIt1[month=" + month + "]";
    }
}
