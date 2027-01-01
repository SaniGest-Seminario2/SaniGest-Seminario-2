package com.sanigest.purchasing.utils.export;

import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.dtos.report.Report606.Row;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The 606's TXT, just as the DGII's Excel tool writes it ({@code GenerarArchivo} macro): header
 * {@code 606|RNC|AAAAMM|registros}, 23 fields per row separated by {@code |}, CRLF and without a line break at the
 * end.
 */
public final class Report606File {

    /** Maximum records per submission. */
    public static final int MAX_ROWS = 10_000;
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final int RNC_LENGTH = 9;

    private Report606File() {}

    public static String fileName(Report606 report) {
        return "DGII_F_606_" + report.taxId() + "_" + report.month().format(MONTH) + ".TXT";
    }

    public static String toContent(Report606 report) {
        var rows = report.valid();
        String header = String.join("|", "606", report.taxId(), report.month().format(MONTH), String.valueOf(rows.size()));
        return Stream.concat(Stream.of(header), rows.stream().map(Report606File::toLine))
            .collect(Collectors.joining("\r\n"));
    }

    private static String toLine(Row row) {
        return String.join("|",
            row.taxId(),                                       // 1  RNC or national ID
            row.taxId().length() == RNC_LENGTH ? "1" : "2",    // 2  Identification type
            row.costType(),                                    // 3  Type of goods and services purchased
            row.ncf(),                                         // 4  NCF
            nullToEmpty(row.modifiedNcf()),                           // 5  Modified NCF
            row.documentDate().format(DATE),                   // 6  Receipt date
            formatDate(row.paidOn()),                                // 7  Payment date
            formatMoney(row.services()),                             // 8  Amount in services
            formatMoney(row.goods()),                                // 9  Amount in goods
            formatMoney(row.invoiced()),                             // 10 Total invoiced
            formatMoney(row.itbis()),                                // 11 ITBIS invoiced
            formatOptionalMoney(row.itbisWithheld()),                     // 12 ITBIS withheld
            formatOptionalMoney(row.taxes().itbisProportional()),         // 13 ITBIS subject to proportionality
            formatOptionalMoney(row.taxes().itbisToCost()),               // 14 ITBIS taken to cost
            formatMoney(row.itbisAdvance()),                         // 15 ITBIS creditable in advance: invoiced − taken to cost
            "",                                              // 16 ITBIS collected in advance: the DGII has not enabled it yet
            nullToEmpty(row.isrType()),                               // 17 ISR withholding type
            formatOptionalMoney(row.isrWithheld()),                       // 18 Income tax withholding amount
            "",                                              // 19 ISR collected in advance: the DGII has not enabled it yet
            formatOptionalMoney(row.taxes().selectiveTax()),              // 20 Selective consumption tax
            formatOptionalMoney(row.taxes().otherTaxes()),                // 21 Other taxes or fees
            formatOptionalMoney(row.taxes().legalTip()),                  // 22 Legal tip
            row.paymentForm());                                // 23 Payment method
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String formatDate(LocalDate value) {
        return value == null ? "" : value.format(DATE);
    }

    private static String formatOptionalMoney(BigDecimal value) {
        return value.signum() == 0 ? "" : formatMoney(value);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2).toPlainString();
    }
}
