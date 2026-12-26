package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.WithholdingCommand;
import com.sanigest.purchasing.enums.WithholdingConcept;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;

/** Reglas de forma de una retención. Las bases disponibles y las tasas las comprueba {@code WithholdingService}. */
public final class WithholdingPolicy {

    static final String BASE_REQUIRED = "Es obligatoria con un concepto de retención";
    static final String CONCEPT_REQUIRED = "Es obligatorio con una base";
    static final String WRONG_TAX = "No es un concepto de este impuesto";

    private WithholdingPolicy() {}

    public static void validate(WithholdingCommand c, ValidationErrors errors) {
        tax(c.isrConcept(), c.isrBase(), true, "withholding.isr", errors);
        tax(c.itbisConcept(), c.itbisBase(), false, "withholding.itbis", errors);
    }

    private static void tax(WithholdingConcept concept, BigDecimal base, boolean isr, String path,
            ValidationErrors errors) {
        if (concept == null && base == null) return;
        if (concept == null) errors.reject(path + "Concept", CONCEPT_REQUIRED);
        else if (concept.isIsr() != isr) errors.reject(path + "Concept", WRONG_TAX);
        if (base == null) errors.reject(path + "Base", BASE_REQUIRED);
        else PurchasePolicy.positive(base, 2, path + "Base", errors);
    }
}
