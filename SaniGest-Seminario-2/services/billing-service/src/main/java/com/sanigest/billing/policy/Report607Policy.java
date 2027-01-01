package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report607.Consumer;
import com.sanigest.billing.dtos.report.Report607.Kind;
import com.sanigest.billing.dtos.report.Report607.PaymentForms;
import com.sanigest.billing.dtos.report.Report607.Problem;
import com.sanigest.billing.dtos.report.Report607.Row;
import com.sanigest.billing.dtos.report.Report607.Totals;
import com.sanigest.billing.dtos.report.Report607.Withheld;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.validation.format.DominicanTaxId;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** What goes in a month's 607 and how (docs/tax-report-607-608.md). No data access. */
public final class Report607Policy {

    /** From this total on, a consumer invoice goes in the file, with the customer's document (Norma General 10-18). */
    static final BigDecimal CONSUMER_FROM = new BigDecimal("250000");
    private static final String CONSUMER_SERIES = "B02";
    private static final String TRADITIONAL = "B";
    /** RNC or national ID: what the format accepts. */
    private static final Pattern TAX_ID = Pattern.compile("\\d{9}|\\d{11}");

    private Report607Policy() {}

    /**
     * What affects the month.
     *
     * @param invoices the month's traditional ones, and those with withholdings in it even if they are from
     * another month or electronic
     * @param notes      the month's traditional ones
     * @param payments   the month's ones in which the customer withheld something
     * @param electronic the month's e-CFs
     */
    public record Source(Collection<Invoice> invoices, List<CreditNote> notes, List<Payment> payments, int electronic, int drafts) {}

    public static Report607 build(YearMonth month, String companyTaxId, Source source) {
        Map<UUID, List<Payment>> withheld = source.payments().stream().collect(Collectors.groupingBy(Payment::getInvoiceId));
        var rows = new ArrayList<Row>();
        var consumer = new Consumer(0, BigDecimal.ZERO, BigDecimal.ZERO, SaleTaxes.NONE, PaymentForms.NONE);
        for (var invoice : source.invoices()) {
            if (!invoice.getNcf().startsWith(TRADITIONAL)) continue;
            boolean ofMonth = YearMonth.from(invoice.getIssueDate()).equals(month);
            if (!isSmallConsumer(invoice.getNcf(), invoice.getTotal())) {
                rows.add(toRow(invoice, ofMonth, withheld.getOrDefault(invoice.getId(), List.of())));
            } else if (ofMonth) {
                consumer = new Consumer(consumer.count() + 1, consumer.amount().add(invoice.getNet()),
                    consumer.itbis().add(invoice.getItbis()), consumer.taxes().plus(invoice.getTaxes()),
                    consumer.paymentForms().plus(paymentForms(invoice)));
            }
        }
        source.notes().forEach(creditNote -> rows.add(toRow(creditNote)));
        rows.sort(Comparator.comparing(Row::issueDate).thenComparing(Row::ncf));
        return new Report607(month, companyTaxId, List.copyOf(rows), calculateTotals(rows), consumer,
            source.electronic(),
            source.drafts(), sum(source.payments()));
    }

    /** @return {@code null} if it is not usable in the format */
    public static String taxId(String value) {
        String digits = DominicanTaxId.normalize(value);
        return digits != null && TAX_ID.matcher(digits).matches() ? digits : null;
    }

    private static boolean isSmallConsumer(String ncf, BigDecimal total) {
        return ncf.startsWith(CONSUMER_SERIES) && total.compareTo(CONSUMER_FROM) < 0;
    }

    private static Row toRow(Invoice invoice, boolean ofMonth, List<Payment> withheld) {
        var amount = invoice.getNet();
        String taxId = taxId(invoice.getCustomerTaxId());
        LocalDate withheldOn = withheld.stream().map(Payment::getPaymentDate).max(Comparator.naturalOrder()).orElse(null);
        return new Row(ofMonth ? Kind.INVOICE : Kind.WITHHOLDING, invoice.getId(), invoice.getNumber(),
            invoice.getCustomerId(),
            invoice.getCustomerName(), taxId, invoice.getNcf(), null, invoice.getIssueDate(), withheldOn, amount,
            invoice.getItbis(),
            invoice.getTaxes(), invoice.getIncomeType(), sum(withheld), paymentForms(invoice),
            findProblems(taxId, true, amount, null));
    }

    private static Row toRow(CreditNote creditNote) {
        var amount = creditNote.getNet();
        String taxId = taxId(creditNote.getCustomerTaxId());
        // The DGII's tool compares the note's amount without ITBIS here.
        boolean needsTaxId = !isSmallConsumer(creditNote.getInvoiceNcf(), amount);
        var refund = creditNote.getRefunded()
            .signum() == 0 ? PaymentForms.NONE : toPaymentForms(creditNote.getRefundMethod(), creditNote.getRefunded());
        var forms = refund.plus(onCredit(creditNote.getTotal().subtract(creditNote.getRefunded())));
        return new Row(Kind.CREDIT_NOTE, creditNote.getInvoiceId(), creditNote.getNumber(), creditNote.getCustomerId(),
            creditNote.getCustomerName(),
            taxId, creditNote.getNcf(), creditNote.getInvoiceNcf(), creditNote.getIssueDate(), null, amount,
            creditNote.getItbis(), creditNote.getTaxes(), creditNote.getIncomeType(),
            Withheld.NONE, forms, findProblems(taxId, needsTaxId, amount, creditNote.getInvoiceNcf()));
    }

    private static List<Problem> findProblems(String taxId, boolean needsTaxId, BigDecimal amount, String modifiedNcf) {
        var problems = new ArrayList<Problem>();
        if (needsTaxId && taxId == null) problems.add(Problem.TAX_ID);
        if (amount.signum() == 0) problems.add(Problem.AMOUNT);
        if (modifiedNcf != null && !modifiedNcf.startsWith(TRADITIONAL)) problems.add(Problem.MODIFIED_NCF);
        return List.copyOf(problems);
    }

    private static PaymentForms paymentForms(Invoice invoice) {
        return paymentForms(invoice.getPaymentCondition(), invoice.getPaymentMethod(), invoice.getTotal());
    }

    static PaymentForms paymentForms(PaymentCondition condition, PaymentMethod method, BigDecimal total) {
        return condition == PaymentCondition.CREDIT ? onCredit(total) : toPaymentForms(method, total);
    }

    private static PaymentForms onCredit(BigDecimal amount) {
        return new PaymentForms(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, amount);
    }

    /** @param method {@code null} in cash ones from before it was requested: cash */
    private static PaymentForms toPaymentForms(PaymentMethod method, BigDecimal amount) {
        var zero = BigDecimal.ZERO;
        return switch (method == null ? PaymentMethod.CASH : method) {
            case CASH -> new PaymentForms(amount, zero, zero, zero);
            case TRANSFER, CHECK -> new PaymentForms(zero, amount, zero, zero);
            case CARD -> new PaymentForms(zero, zero, amount, zero);
        };
    }

    private static Totals calculateTotals(List<Row> rows) {
        var ofMonth = rows.stream().filter(row -> row.kind() != Kind.WITHHOLDING).toList();
        return new Totals(sum(ofMonth, Row::amount), sum(ofMonth, Row::itbis),
            ofMonth.stream().map(row -> row.kind() == Kind.CREDIT_NOTE ? row.taxes().negate() : row.taxes())
                .reduce(SaleTaxes.NONE, SaleTaxes::plus),
            rows.stream().map(Row::withheld).reduce(Withheld.NONE, Withheld::plus));
    }

    /** Credit notes subtract. */
    private static BigDecimal sum(List<Row> rows, Function<Row, BigDecimal> amount) {
        return rows.stream().map(row -> row.kind() == Kind.CREDIT_NOTE ? amount.apply(row).negate() : amount.apply(row))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Withheld sum(List<Payment> payments) {
        return payments.stream().map(payment -> new Withheld(payment.getItbisWithheld(), payment.getIsrWithheld()))
            .reduce(Withheld.NONE, Withheld::plus);
    }
}
