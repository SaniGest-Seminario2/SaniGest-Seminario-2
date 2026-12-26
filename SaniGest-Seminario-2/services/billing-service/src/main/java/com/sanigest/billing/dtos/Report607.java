package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.SaleTaxes;
import com.sanigest.billing.enums.IncomeType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * El 607 de un mes, antes de escribirlo ({@code TaxReportFile}). {@code taxId} es el de la empresa, {@code null} si le falta o
 * no es válido.
 *
 * @param electronic e-CF del mes: la DGII ya los tiene y no se reportan
 * @param withheld   todo lo que retuvieron los clientes en el mes, también en e-CF
 */
public record Report607(YearMonth month, String taxId, List<Row> rows, Totals totals, Consumer consumer, int electronic,
    int drafts, Withheld withheld) {

    /** Factura o nota del mes, o factura anterior que se reenvía por lo que retuvo el cliente. */
    public enum Kind { INVOICE, CREDIT_NOTE, WITHHOLDING }

    /** Lo que impide enviar la fila. */
    public enum Problem { TAX_ID, AMOUNT, MODIFIED_NCF }

    /** Cómo se cobró, con ITBIS y {@code taxes}. Lo vendido a crédito no cambia al cobrarse. */
    public record PaymentForms(BigDecimal cash, BigDecimal transfer, BigDecimal card, BigDecimal credit) {

        public static final PaymentForms NONE = new PaymentForms(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        public PaymentForms plus(PaymentForms o) {
            return new PaymentForms(cash.add(o.cash), transfer.add(o.transfer), card.add(o.card), credit.add(o.credit));
        }
    }

    public record Withheld(BigDecimal itbis, BigDecimal isr) {

        public static final Withheld NONE = new Withheld(BigDecimal.ZERO, BigDecimal.ZERO);

        public Withheld plus(Withheld o) {
            return new Withheld(itbis.add(o.itbis), isr.add(o.isr));
        }
    }

    /** {@code amount} va sin ITBIS ni {@code taxes}. */
    public record Row(Kind kind, UUID invoiceId, String number, UUID customerId, String customerName, String taxId, String ncf,
        String modifiedNcf, LocalDate issueDate, LocalDate withheldOn, BigDecimal amount, BigDecimal itbis,
        SaleTaxes taxes, IncomeType incomeType, Withheld withheld, PaymentForms paymentForms, List<Problem> problems) {

        /** Sin importes ni documentos fiscales. */
        @Override
        public String toString() {
            return "Row[kind=" + kind + ", number=" + number + ", problems=" + problems + "]";
        }
    }

    public record Totals(BigDecimal invoiced, BigDecimal itbis, SaleTaxes taxes, Withheld withheld) {}

    /** Facturas de consumo que no llegan al mínimo: se declaran como totales al enviar el archivo. */
    public record Consumer(int count, BigDecimal amount, BigDecimal itbis, SaleTaxes taxes, PaymentForms paymentForms) {}

    /** Las que admite el archivo. */
    public List<Row> valid() {
        return rows.stream().filter(r -> r.problems().isEmpty()).toList();
    }

    @Override
    public String toString() {
        return "Report607[month=" + month + ", rows=" + rows.size() + "]";
    }
}
