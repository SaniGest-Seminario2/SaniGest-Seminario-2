package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.entity.embeddable.AddedTaxes;

import java.math.BigDecimal;
import java.util.List;

/**
 * An {@code ImpuestoAdicional} of an e-CF.
 *
 * @param code   {@code TipoImpuesto}: table I of the DGII's e-CF format, {@code 001} to {@code 039}
 * @param amount what it adds to the document's total
 */
public record AdditionalTax(String code, BigDecimal amount) {

    public static final String LEGAL_TIP = "001";
    /** Contribution to the Development of Telecommunications. */
    public static final String CDT = "002";
    /** Selective tax on telecommunications services. */
    public static final String SELECTIVE_TELECOM = "004";
    /** First registration of vehicles: the only one in the selective tax's range that is not one. */
    static final String FIRST_PLATE = "005";

    /** Each code in its column of the 606. One the table does not have today goes to other taxes: it is not lost. */
    public static AddedTaxes classify(List<AdditionalTax> taxes) {
        return taxes.stream().map(AdditionalTax::classified).reduce(AddedTaxes.NONE, AddedTaxes::plus);
    }

    private AddedTaxes classified() {
        if (code.equals(LEGAL_TIP)) return new AddedTaxes(null, null, amount);
        boolean selective = code.matches("0[0-3][0-9]") && code.compareTo(CDT) > 0 && !code.equals(FIRST_PLATE);
        return selective ? new AddedTaxes(amount, null, null) : new AddedTaxes(null, amount, null);
    }
}
