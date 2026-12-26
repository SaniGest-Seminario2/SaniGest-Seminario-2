package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.PurchaseTaxes;
import com.sanigest.purchasing.enums.WithholdingConcept;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * El 606 de un mes, antes de escribirlo ({@code Report606File}). {@code taxId} es el de la empresa, {@code null} si le
 * falta o no es válido.
 */
public record Report606(YearMonth month, String taxId, List<Row> rows, Totals totals, List<Excluded> excluded, int drafts,
    List<Withheld> withheld) {

    /** Compra del mes, nota del mes, o comprobante anterior que se reenvía por lo retenido al pagarlo. */
    public enum Kind { PURCHASE, NOTE, WITHHOLDING }

    /** Lo que impide enviar la fila. */
    public enum Problem { TAX_ID, NCF, AMOUNT, DUPLICATED }

    /**
     * {@code OPENING_BALANCE}: se retuvo al pagar un saldo inicial. Su factura la declaró otro sistema y aquí faltan los
     * datos para reenviarla.
     */
    public enum Reason { WITHOUT_NCF, CONSUMER, OPENING_BALANCE }

    /** Una fila del formato. Los códigos ({@code costType}, {@code isrType}, {@code paymentForm}) son los de la DGII. */
    public record Row(Kind kind, UUID purchaseId, String number, UUID supplierId, String supplierName, String taxId,
        String costType, String ncf, String modifiedNcf, LocalDate documentDate, LocalDate paidOn, BigDecimal services,
        BigDecimal goods, BigDecimal itbis, PurchaseTaxes taxes, BigDecimal itbisWithheld, String isrType,
        BigDecimal isrWithheld, String paymentForm, List<Problem> problems) {

        public BigDecimal invoiced() {
            return services.add(goods);
        }

        /** ITBIS por adelantar, como lo calcula la herramienta de la DGII. */
        public BigDecimal itbisAdvance() {
            return itbis.subtract(taxes.itbisToCost());
        }

        /** Sin importes ni documentos fiscales. */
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

    /** Las que admite el archivo. */
    public List<Row> valid() {
        return rows.stream().filter(r -> r.problems().isEmpty()).toList();
    }

    @Override
    public String toString() {
        return "Report606[month=" + month + ", rows=" + rows.size() + "]";
    }
}
