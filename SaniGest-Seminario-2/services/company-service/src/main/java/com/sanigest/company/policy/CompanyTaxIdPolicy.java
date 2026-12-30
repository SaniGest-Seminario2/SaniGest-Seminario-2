package com.sanigest.company.policy;

import com.sanigest.company.enums.CompanyType;
import com.sanigest.validation.DominicanTaxId;

import java.util.Optional;

/**
 * The company's fiscal document, with the same rule as the customers': a legal entity is identified with an RNC; a
 * natural person, with a national ID or with an RNC if they are registered. The check digit is always verified,
 * because this document identifies the issuer on the receipts.
 */
public final class CompanyTaxIdPolicy {

    static final String INVALID_RNC = "Debe ser un RNC válido (9 dígitos)";
    static final String INVALID_TAX_ID = "Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido";

    private CompanyTaxIdPolicy() {}

    /** The error's message, or empty if it is valid. Without a document it says nothing: the DTO validates that it is required. */
    public static Optional<String> violation(CompanyType type, String taxId) {
        if (DominicanTaxId.normalize(taxId) == null) return Optional.empty();
        if (type == CompanyType.PERSONA_JURIDICA) {
            return DominicanTaxId.isValidRnc(taxId) ? Optional.empty() : Optional.of(INVALID_RNC);
        }
        return DominicanTaxId.isValid(taxId) ? Optional.empty() : Optional.of(INVALID_TAX_ID);
    }
}
