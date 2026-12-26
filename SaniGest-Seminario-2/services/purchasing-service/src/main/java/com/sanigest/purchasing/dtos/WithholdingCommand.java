package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.WithholdingConcept;

import java.math.BigDecimal;

/**
 * Lo que se retiene en un pago: el concepto y la base de cada impuesto; los importes los calcula el servicio con la tasa
 * vigente en la fecha del pago. {@link #NONE} si no se retiene.
 */
public record WithholdingCommand(WithholdingConcept isrConcept, BigDecimal isrBase, WithholdingConcept itbisConcept,
    BigDecimal itbisBase) {

    public static final WithholdingCommand NONE = new WithholdingCommand(null, null, null, null);

    public boolean isEmpty() {
        return equals(NONE);
    }

    /** Sin importes. */
    @Override
    public String toString() {
        return "WithholdingCommand[isr=" + isrConcept + ", itbis=" + itbisConcept + "]";
    }
}
