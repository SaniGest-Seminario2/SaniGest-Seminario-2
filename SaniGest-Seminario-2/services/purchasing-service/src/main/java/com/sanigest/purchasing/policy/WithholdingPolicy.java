package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;

/** Form rules of a withholding. {@code WithholdingService} checks the available bases and the rates. */
public final class WithholdingPolicy {

    static final String BASE_REQUIRED = "requiredWithWithholdingConcept";
    static final String CONCEPT_REQUIRED = "requiredWithBase";
    static final String WRONG_TAX = "withholdingWrongTax";

    private WithholdingPolicy() {}

    public static void validate(WithholdingCommand command, ValidationErrors errors) {
        validateTax(command.isrConcept(), command.isrBase(), true, "withholding.isr", errors);
        validateTax(command.itbisConcept(), command.itbisBase(), false, "withholding.itbis", errors);
    }

    private static void validateTax(WithholdingConcept concept, BigDecimal base, boolean isr, String path,
            ValidationErrors errors) {
        if (concept == null && base == null) return;
        if (concept == null) errors.reject(path + "Concept", CONCEPT_REQUIRED);
        else if (concept.isIsr() != isr) errors.reject(path + "Concept", WRONG_TAX);
        if (base == null) errors.reject(path + "Base", BASE_REQUIRED);
        else PurchasePolicy.validatePositive(base, 2, path + "Base", errors);
    }
}
