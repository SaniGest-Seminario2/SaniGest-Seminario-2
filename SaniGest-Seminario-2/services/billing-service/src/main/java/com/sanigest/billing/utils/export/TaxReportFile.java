package com.sanigest.billing.utils.export;

import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report608;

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
        return write("607", report.taxId(), report.month(),
            report.valid().stream().map(TaxReportFile::toLine).toList());
    }

    public static TaxReportFile of(Report608 report) {
        return write("608", report.taxId(), report.month(), report.valid().stream()
            .flatMap(range -> LongStream.rangeClosed(range.from(), range.to())
                .mapToObj(sequence -> String.join("|", range.series() + String.format("%08d", sequence),
                    range.voidedOn().format(DATE), range.type().code())))
            .toList());
    }

    private static TaxReportFile write(String format, String taxId, YearMonth month, List<String> lines) {
        String period = month.format(MONTH);
        String header = String.join("|", format, taxId, period, String.valueOf(lines.size()));
        return new TaxReportFile("DGII_F_" + format + "_" + taxId + "_" + period + ".TXT",
            String.join("\r\n", Stream.concat(Stream.of(header), lines.stream()).toList()), lines.size());
    }

    private static String toLine(Report607.Row row) {
        return String.join("|",
            nullToEmpty(row.taxId()),                                 // 1  RNC or national ID
            idType(row.taxId()),                               // 2  Identification type
            row.ncf(),                                         // 3  NCF
            nullToEmpty(row.modifiedNcf()),                           // 4  Modified NCF
            row.incomeType().code(),                           // 5  Income type
            row.issueDate().format(DATE),                      // 6  Receipt date
            formatDate(row.withheldOn()),                            // 7  Withholding date
            formatMoney(row.amount()),                               // 8  Amount invoiced
            formatMoney(row.itbis()),                                // 9  ITBIS invoiced
            formatOptionalMoney(row.withheld().itbis()),                  // 10 ITBIS withheld by third parties
            "",                                              // 11 ITBIS collected in advance: the DGII has not enabled it yet
            formatOptionalMoney(row.withheld().isr()),                    // 12 Income tax withheld by third parties
            "",                                              // 13 ISR collected in advance: the DGII has not enabled it yet
            formatOptionalMoney(row.taxes().selectiveTax()),              // 14 Selective consumption tax
            formatOptionalMoney(row.taxes().otherTaxes()),                // 15 Other taxes or fees
            formatOptionalMoney(row.taxes().legalTip()),                  // 16 Legal tip
            formatOptionalMoney(row.paymentForms().cash()),               // 17 Cash
            formatOptionalMoney(row.paymentForms().transfer()),           // 18 Check, transfer or deposit
            formatOptionalMoney(row.paymentForms().card()),               // 19 Card
            formatOptionalMoney(row.paymentForms().credit()),             // 20 Credit sale
            "",                                              // 21 Gift vouchers or certificates
            "",                                              // 22 Barter
            "");                                             // 23 Other forms of sale
    }

    private static String idType(String taxId) {
        if (taxId == null) return "";
        return taxId.length() == RNC_LENGTH ? "1" : "2";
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

    /** No fiscal documents. */
    @Override
    public String toString() {
        return "TaxReportFile[records=" + records + "]";
    }
}
