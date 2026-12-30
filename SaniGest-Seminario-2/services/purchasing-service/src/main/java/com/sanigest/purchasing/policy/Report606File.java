package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.dtos.Report606.Row;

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

    public static String name(Report606 report) {
        return "DGII_F_606_" + report.taxId() + "_" + report.month().format(MONTH) + ".TXT";
    }

    public static String content(Report606 report) {
        var rows = report.valid();
        String header = String.join("|", "606", report.taxId(), report.month().format(MONTH), String.valueOf(rows.size()));
        return Stream.concat(Stream.of(header), rows.stream().map(Report606File::line)).collect(Collectors.joining("\r\n"));
    }

    private static String line(Row r) {
        return String.join("|",
            r.taxId(),                                       // 1  RNC or national ID
            r.taxId().length() == RNC_LENGTH ? "1" : "2",    // 2  Identification type
            r.costType(),                                    // 3  Type of goods and services purchased
            r.ncf(),                                         // 4  NCF
            text(r.modifiedNcf()),                           // 5  Modified NCF
            r.documentDate().format(DATE),                   // 6  Receipt date
            date(r.paidOn()),                                // 7  Payment date
            money(r.services()),                             // 8  Amount in services
            money(r.goods()),                                // 9  Amount in goods
            money(r.invoiced()),                             // 10 Total invoiced
            money(r.itbis()),                                // 11 ITBIS invoiced
            optional(r.itbisWithheld()),                     // 12 ITBIS withheld
            optional(r.taxes().itbisProportional()),         // 13 ITBIS subject to proportionality
            optional(r.taxes().itbisToCost()),               // 14 ITBIS taken to cost
            money(r.itbisAdvance()),                         // 15 ITBIS creditable in advance: invoiced − taken to cost
            "",                                              // 16 ITBIS collected in advance: the DGII has not enabled it yet
            text(r.isrType()),                               // 17 ISR withholding type
            optional(r.isrWithheld()),                       // 18 Income tax withholding amount
            "",                                              // 19 ISR collected in advance: the DGII has not enabled it yet
            optional(r.taxes().selectiveTax()),              // 20 Selective consumption tax
            optional(r.taxes().otherTaxes()),                // 21 Other taxes or fees
            optional(r.taxes().legalTip()),                  // 22 Legal tip
            r.paymentForm());                                // 23 Payment method
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String date(LocalDate value) {
        return value == null ? "" : value.format(DATE);
    }

    private static String optional(BigDecimal value) {
        return value.signum() == 0 ? "" : money(value);
    }

    private static String money(BigDecimal value) {
        return value.setScale(2).toPlainString();
    }
}
