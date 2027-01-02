package com.sanigest.purchasing.dtos.report;

import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.category.WithholdingConcept;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * A month's 606, before writing it ({@code Report606File}). {@code taxId} is the company's, {@code null} if it is
 * missing or not valid.
 */
public record Report606(YearMonth month, String taxId, List<Row> rows, Totals totals, List<Excluded> excluded, int drafts,
    List<Withheld> withheld) {

    /** Purchase of the month, note of the month, or earlier document that is sent again because of what was withheld when paying it. */
    public enum Kind { PURCHASE, NOTE, WITHHOLDING }

    /** What prevents sending the row. */
    public enum Problem { TAX_ID, NCF, AMOUNT, DUPLICATED }

    /**
     * {@code OPENING_BALANCE}: it was withheld when paying an opening balance. Another system filed its invoice and the
     * data to send it again is missing here.
     */
    public enum Reason { WITHOUT_NCF, CONSUMER, OPENING_BALANCE }

    /** A row of the form. The codes ({@code costType}, {@code isrType}, {@code paymentForm}) are the DGII's. */
    public record Row(Kind kind, UUID purchaseId, String number, UUID supplierId, String supplierName, String taxId,
        String costType, String ncf, String modifiedNcf, LocalDate documentDate, LocalDate paidOn, BigDecimal services,
        BigDecimal goods, BigDecimal itbis, PurchaseTaxes taxes, BigDecimal itbisWithheld, String isrType,
        BigDecimal isrWithheld, String paymentForm, List<Problem> problems) {

        public BigDecimal invoiced() {
            return services.add(goods);
        }

        /** ITBIS creditable in advance, as the DGII's tool calculates it. */
        public BigDecimal itbisAdvance() {
            return itbis.subtract(taxes.itbisToCost());
        }

        /** No amounts or fiscal documents. */
        @Override
        public String toString() {
            return "Row[kind=" + kind + ", number=" + number + ", problems=" + problems + "]";
        }
    }

    public record Totals(BigDecimal invoiced, BigDecimal itbis, BigDecimal itbisWithheld, BigDecimal isrWithheld,
        PurchaseTaxes taxes) {}

    public record Excluded(UUID purchaseId, String number, String supplierName, LocalDate documentDate, BigDecimal total,
        Reason reason) {}

    public record Withheld(WithholdingConcept concept, BigDecimal rate, BigDecimal base, BigDecimal amount) {}

    /** The ones the file accepts. */
    public List<Row> valid() {
        return rows.stream().filter(row -> row.problems().isEmpty()).toList();
    }

    @Override
    public String toString() {
        return "Report606[month=" + month + ", rows=" + rows.size() + "]";
    }
}
