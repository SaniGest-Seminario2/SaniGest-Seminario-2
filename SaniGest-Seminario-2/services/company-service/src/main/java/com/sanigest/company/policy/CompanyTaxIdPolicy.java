package com.sanigest.company.policy;

import com.sanigest.company.enums.CompanyType;
import com.sanigest.validation.DominicanTaxId;

import java.util.Optional;

/**
 * Documento fiscal de la empresa, con la misma regla que el de los clientes: una persona jurídica se identifica con
 * RNC; una persona física, con cédula o con RNC si está inscrita. Siempre se comprueba el dígito verificador, porque
 * este documento identifica al emisor en los comprobantes.
 */
public final class CompanyTaxIdPolicy {

    static final String INVALID_RNC = "Debe ser un RNC válido (9 dígitos)";
    static final String INVALID_TAX_ID = "Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido";

    private CompanyTaxIdPolicy() {}

    /** Mensaje del error, o vacío si es válido. Sin documento no opina: la obligatoriedad la valida el DTO. */
    public static Optional<String> violation(CompanyType type, String taxId) {
        if (DominicanTaxId.normalize(taxId) == null) return Optional.empty();
        if (type == CompanyType.PERSONA_JURIDICA) {
            return DominicanTaxId.isValidRnc(taxId) ? Optional.empty() : Optional.of(INVALID_RNC);
        }
        return DominicanTaxId.isValid(taxId) ? Optional.empty() : Optional.of(INVALID_TAX_ID);
    }
}
