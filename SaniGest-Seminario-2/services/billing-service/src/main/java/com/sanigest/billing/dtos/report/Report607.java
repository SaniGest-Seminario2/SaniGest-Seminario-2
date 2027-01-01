package com.sanigest.billing.dtos.report;

import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.type.IncomeType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * A month's 607, before writing it ({@code TaxReportFile}). {@code taxId} is the company's, {@code null} if it is missing or
 * not valid.
 *
 * @param electronic the month's e-CFs: the DGII already has them and they are not reported
 * @param withheld   everything customers withheld in the month, e-CFs included
 */
public record Report607(YearMonth month, String taxId, List<Row> rows, Totals totals, Consumer consumer, int electronic,
    int drafts, Withheld withheld) {

    /** Invoice or note of the month, or an earlier invoice resubmitted because of what the customer withheld. */
    public enum Kind { INVOICE, CREDIT_NOTE, WITHHOLDING }

    /** What prevents sending the row. */
    public enum Problem { TAX_ID, AMOUNT, MODIFIED_NCF }

    /** How it was collected, with ITBIS and {@code taxes}. What was sold on credit does not change when it is collected. */
    public record PaymentForms(BigDecimal cash, BigDecimal transfer, BigDecimal card, BigDecimal credit) {

        public static final PaymentForms NONE = new PaymentForms(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        public PaymentForms plus(PaymentForms other) {
            return new PaymentForms(cash.add(other.cash), transfer.add(other.transfer), card.add(other.card),
                credit.add(other.credit));
        }
    }

    public record Withheld(BigDecimal itbis, BigDecimal isr) {

        public static final Withheld NONE = new Withheld(BigDecimal.ZERO, BigDecimal.ZERO);

        public Withheld plus(Withheld other) {
            return new Withheld(itbis.add(other.itbis), isr.add(other.isr));
        }
    }

    /** {@code amount} is without ITBIS or {@code taxes}. */
    public record Row(Kind kind, UUID invoiceId, String number, UUID customerId, String customerName, String taxId, String ncf,
        String modifiedNcf, LocalDate issueDate, LocalDate withheldOn, BigDecimal amount, BigDecimal itbis,
        SaleTaxes taxes, IncomeType incomeType, Withheld withheld, PaymentForms paymentForms, List<Problem> problems) {

        /** No amounts or fiscal documents. */
        @Override
        public String toString() {
            return "Row[kind=" + kind + ", number=" + number + ", problems=" + problems + "]";
        }
    }

    public record Totals(BigDecimal invoiced, BigDecimal itbis, SaleTaxes taxes, Withheld withheld) {}

    /** Consumer invoices that do not reach the minimum: they are reported as totals when submitting the file. */
    public record Consumer(int count, BigDecimal amount, BigDecimal itbis, SaleTaxes taxes, PaymentForms paymentForms) {}

    /** The ones the file accepts. */
    public List<Row> valid() {
        return rows.stream().filter(row -> row.problems().isEmpty()).toList();
    }

    @Override
    public String toString() {
        return "Report607[month=" + month + ", rows=" + rows.size() + "]";
    }
}
