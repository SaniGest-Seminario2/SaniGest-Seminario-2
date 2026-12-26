package com.sanigest.gateway.dtos;

/**
 * Lo que aún se puede retener de una cuenta por pagar. {@code isrConcept} es el que ya usó un pago (los siguientes no
 * pueden usar otro); {@code supplierTaxId} orienta la elección: 9 dígitos, empresa; 11, persona física.
 */
public record WithholdableBody(String isrBase, String itbisBase, String isrConcept, String supplierTaxId) {

    /** Sin el RNC o la cédula: un log accidental no debe registrarlos. */
    @Override
    public String toString() {
        return "WithholdableBody[isrBase=" + isrBase + ", itbisBase=" + itbisBase + "]";
    }
}
