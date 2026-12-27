package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.AddedTaxes;

import java.math.BigDecimal;
import java.util.List;

/**
 * Un {@code ImpuestoAdicional} de un e-CF.
 *
 * @param code   {@code TipoImpuesto}: tabla I del formato e-CF de la DGII, {@code 001} a {@code 039}
 * @param amount lo que suma al total del documento
 */
public record AdditionalTax(String code, BigDecimal amount) {

    public static final String LEGAL_TIP = "001";
    /** Contribución al Desarrollo de las Telecomunicaciones. */
    public static final String CDT = "002";
    /** Selectivo sobre los servicios de telecomunicaciones. */
    public static final String SELECTIVE_TELECOM = "004";
    /** Primer registro de vehículos: el único del rango del selectivo que no lo es. */
    static final String FIRST_PLATE = "005";

    /** Cada código en su columna del 606. Uno que la tabla no tenga hoy va a otros impuestos: no se pierde. */
    public static AddedTaxes classify(List<AdditionalTax> taxes) {
        return taxes.stream().map(AdditionalTax::classified).reduce(AddedTaxes.NONE, AddedTaxes::plus);
    }

    private AddedTaxes classified() {
        if (code.equals(LEGAL_TIP)) return new AddedTaxes(null, null, amount);
        boolean selective = code.matches("0[0-3][0-9]") && code.compareTo(CDT) > 0 && !code.equals(FIRST_PLATE);
        return selective ? new AddedTaxes(amount, null, null) : new AddedTaxes(null, amount, null);
    }
}
