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
 * Los TXT del 607 y del 608, igual que los escriben las herramientas de Excel de la DGII: encabezado
 * {@code formato|RNC|AAAAMM|registros}, campos separados por {@code |}, CRLF y sin salto al final.
 */
public record TaxReportFile(String name, String content, int records) {

    /** Máximos de registros por envío, de los instructivos. */
    public static final int MAX_607 = 65_000;
    public static final int MAX_608 = 4_999;
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final int RNC_LENGTH = 9;
    /** Ingresos por operaciones (no financieros). */
    private static final String INCOME_TYPE = "1";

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
            text(r.taxId()),                                 // 1  RNC o cédula
            idType(r.taxId()),                               // 2  Tipo de identificación
            r.ncf(),                                         // 3  NCF
            text(r.modifiedNcf()),                           // 4  NCF modificado
            INCOME_TYPE,                                     // 5  Tipo de ingreso
            r.issueDate().format(DATE),                      // 6  Fecha del comprobante
            date(r.withheldOn()),                            // 7  Fecha de retención
            money(r.amount()),                               // 8  Monto facturado
            money(r.itbis()),                                // 9  ITBIS facturado
            optional(r.withheld().itbis()),                  // 10 ITBIS retenido por terceros
            "",                                              // 11 ITBIS percibido: la DGII aún no lo habilita
            optional(r.withheld().isr()),                    // 12 Retención de renta por terceros
            "",                                              // 13 ISR percibido: la DGII aún no lo habilita
            "",                                              // 14 Impuesto selectivo al consumo: no se registra
            "",                                              // 15 Otros impuestos o tasas: no se registra
            "",                                              // 16 Propina legal: no se registra
            optional(r.paymentForms().cash()),               // 17 Efectivo
            optional(r.paymentForms().transfer()),           // 18 Cheque, transferencia o depósito
            optional(r.paymentForms().card()),               // 19 Tarjeta
            optional(r.paymentForms().credit()),             // 20 Venta a crédito
            "",                                              // 21 Bonos o certificados de regalo
            "",                                              // 22 Permuta
            "");                                             // 23 Otras formas de venta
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

    /** Sin documentos fiscales. */
    @Override
    public String toString() {
        return "TaxReportFile[records=" + records + "]";
    }
}
