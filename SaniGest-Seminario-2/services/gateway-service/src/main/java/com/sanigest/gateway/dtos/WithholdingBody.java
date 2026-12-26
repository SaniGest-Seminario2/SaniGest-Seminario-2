package com.sanigest.gateway.dtos;

/** Lo retenido a un proveedor en un pago. {@code isr} o {@code itbis} es {@code null} si ese impuesto no se retuvo. */
public record WithholdingBody(Tax isr, Tax itbis) {

    /** {@code rate} es el porcentaje que regía en la fecha del pago; {@code amount}, base por tasa. */
    public record Tax(String concept, String rate, String base, String amount) {}
}
