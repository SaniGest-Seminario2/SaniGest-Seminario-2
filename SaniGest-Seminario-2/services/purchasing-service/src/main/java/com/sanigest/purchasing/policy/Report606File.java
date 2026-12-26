package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.dtos.Report606.Row;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * El TXT del 606, igual que lo escribe la herramienta de Excel de la DGII (macro {@code GenerarArchivo}): encabezado
 * {@code 606|RNC|AAAAMM|registros}, 23 campos por fila separados por {@code |}, CRLF y sin salto al final.
 */
public final class Report606File {

    /** Máximo de registros por envío. */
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
            r.taxId(),                                       // 1  RNC o cédula
            r.taxId().length() == RNC_LENGTH ? "1" : "2",    // 2  Tipo de identificación
            r.costType(),                                    // 3  Tipo de bienes y servicios comprados
            r.ncf(),                                         // 4  NCF
            text(r.modifiedNcf()),                           // 5  NCF modificado
            r.documentDate().format(DATE),                   // 6  Fecha del comprobante
            date(r.paidOn()),                                // 7  Fecha de pago
            money(r.services()),                             // 8  Monto en servicios
            money(r.goods()),                                // 9  Monto en bienes
            money(r.invoiced()),                             // 10 Total facturado
            money(r.itbis()),                                // 11 ITBIS facturado
            optional(r.itbisWithheld()),                     // 12 ITBIS retenido
            "",                                              // 13 ITBIS sujeto a proporcionalidad: no se registra
            "",                                              // 14 ITBIS llevado al costo: no se registra
            money(r.itbis()),                                // 15 ITBIS por adelantar: facturado − llevado al costo
            "",                                              // 16 ITBIS percibido: la DGII aún no lo habilita
            text(r.isrType()),                               // 17 Tipo de retención en ISR
            optional(r.isrWithheld()),                       // 18 Monto de la retención de renta
            "",                                              // 19 ISR percibido: la DGII aún no lo habilita
            "",                                              // 20 Impuesto selectivo al consumo: no se registra
            "",                                              // 21 Otros impuestos o tasas: no se registra
            "",                                              // 22 Propina legal: no se registra
            r.paymentForm());                                // 23 Forma de pago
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
