package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.Report607;
import com.sanigest.billing.dtos.Report608;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/**
 * The 607 and 608 TXT files, written just as the DGII's Excel tools do: header
 * {@code formato|RNC|AAAAMM|registros}, fields separated by {@code |}, CRLF and no trailing line
 * break.
 */
public record TaxReportFile(String name, String content, int records) {

    /** Maximum records per submission, from the instructions. */
    public static final int MAX_607 = 65_000;
    public static final int MAX_608 = 4_999;
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final int RNC_LENGTH = 9;

    public static TaxReportFile of(Report607 report) {
        return write("607", report.taxId(), report.month(), report.valid().stream().map(TaxReportFile::line).toList());
    }

    public static TaxReportFile of(Report608 report) {
        return write("608", report.taxId(), report.month(), report.valid().stream()
            .flatMap(r -> LongStream.rangeClosed(r.from(), r.to())
                .mapToObj(n -> String.join("|", r.series() + String.format("%08d", n), r.voidedOn().format(DATE), r.type().code())))
            .toList());
    }

    private static TaxReportFile write(String format, String taxId, YearMonth month, List<String> lines) {
        String period = month.format(MONTH);
        String header = String.join("|", format, taxId, period, String.valueOf(lines.size()));
        return new TaxReportFile("DGII_F_" + format + "_" + taxId + "_" + period + ".TXT",
            String.join("\r\n", Stream.concat(Stream.of(header), lines.stream()).toList()), lines.size());
    }

    private static String line(Report607.Row r) {
        return String.join("|",
            text(r.taxId()),                                 // 1  RNC or national ID
            idType(r.taxId()),                               // 2  Identification type
            r.ncf(),                                         // 3  NCF
            text(r.modifiedNcf()),                           // 4  Modified NCF
            r.incomeType().code(),                           // 5  Income type
            r.issueDate().format(DATE),                      // 6  Receipt date
            date(r.withheldOn()),                            // 7  Withholding date
            money(r.amount()),                               // 8  Amount invoiced
            money(r.itbis()),                                // 9  ITBIS invoiced
            optional(r.withheld().itbis()),                  // 10 ITBIS withheld by third parties
            "",                                              // 11 ITBIS collected in advance: the DGII has not enabled it yet
            optional(r.withheld().isr()),                    // 12 Income tax withheld by third parties
            "",                                              // 13 ISR collected in advance: the DGII has not enabled it yet
            optional(r.taxes().selectiveTax()),              // 14 Selective consumption tax
            optional(r.taxes().otherTaxes()),                // 15 Other taxes or fees
            optional(r.taxes().legalTip()),                  // 16 Legal tip
            optional(r.paymentForms().cash()),               // 17 Cash
            optional(r.paymentForms().transfer()),           // 18 Check, transfer or deposit
            optional(r.paymentForms().card()),               // 19 Card
            optional(r.paymentForms().credit()),             // 20 Credit sale
            "",                                              // 21 Gift vouchers or certificates
            "",                                              // 22 Barter
            "");                                             // 23 Other forms of sale
    }

    private static String idType(String taxId) {
        if (taxId == null) return "";
        return taxId.length() == RNC_LENGTH ? "1" : "2";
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

    /** No fiscal documents. */
    @Override
    public String toString() {
        return "TaxReportFile[records=" + records + "]";
    }
}
