package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.WithholdingConcept;

import java.math.BigDecimal;

/**
 * Lo que aún se puede retener de un registro.
 *
 * @param isrBase       servicios sin ITBIS, con sus notas, a los que todavía no se les retuvo ISR
 * @param itbisBase     ITBIS facturado, con sus notas, del que todavía no se retuvo
 * @param isrConcept    el que ya usó un pago anterior ({@code null} si ninguno): el 606 admite uno por comprobante
 * @param supplierTaxId documento del proveedor (9 dígitos, empresa; 11, persona física) o {@code null}
 */
public record Withholdable(BigDecimal isrBase, BigDecimal itbisBase, WithholdingConcept isrConcept,
    String supplierTaxId) {

    /** Sin importes ni documento. */
    @Override
    public String toString() {
        return "Withholdable[isrConcept=" + isrConcept + "]";
    }
}
