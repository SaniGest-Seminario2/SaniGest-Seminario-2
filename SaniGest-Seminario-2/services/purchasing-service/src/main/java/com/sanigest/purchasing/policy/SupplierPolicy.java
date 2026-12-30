package com.sanigest.purchasing.policy;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.validation.DominicanTaxId;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Business rules of the creation and the edit that combine several fields. Without Spring or a database: it is pure, tested code.
 * <ul>
 *   <li>The category is required.</li>
 *   <li>The document is required (the DGII's purchase report demands it): it is a national ID (11 digits) or an RNC (9 digits) with a
 *   valid check
 *       digit. A supplier may be a natural or a legal person, so both are accepted.</li>
 *   <li>Credit and Both require a term of 15, 30, 60 or 90 days; Cash accepts no term (suppliers screen:
 *       "No aplica").</li>
 *   <li>Credit and Both require a phone number or an email: with a debt involved it must be possible to contact them.</li>
 * </ul>
 * It returns the command with the document normalized (digits only). It accumulates the errors in the
 * {@code campo: mensaje; ...} format of the validation responses.
 */
public final class SupplierPolicy {

    public static final Set<Integer> CREDIT_TERM_DAYS = Set.of(15, 30, 60, 90);

    static final String TAX_ID_REQUIRED = "taxId: Es obligatorio";
    static final String CATEGORY_REQUIRED = "category: Es obligatorio";
    static final String INVALID_TAX_ID = "taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido";
    static final String CREDIT_TERM_REQUIRED = "creditTermDays: Es obligatorio cuando la condición de pago es a crédito";
    static final String CREDIT_TERM_NOT_ALLOWED = "creditTermDays: No aplica cuando la condición de pago es de contado";
    static final String CREDIT_TERM_INVALID = "creditTermDays: Debe ser 15, 30, 60 o 90 días";

    static final String CONTACT_REQUIRED = "phone: Con crédito, indica un teléfono o un correo";

    private SupplierPolicy() {}

    public static CreateSupplierCommand apply(CreateSupplierCommand command) {
        List<String> errors = new ArrayList<>();

        String taxId = DominicanTaxId.normalize(command.taxId());
        if (taxId == null) {
            errors.add(TAX_ID_REQUIRED);
        } else if (!DominicanTaxId.isValid(taxId)) {
            errors.add(INVALID_TAX_ID);
        }
        if (command.category() == null) {
            errors.add(CATEGORY_REQUIRED);
        }

        Integer days = command.creditTermDays();
        if (command.paymentTerm().requiresCreditTerm()) {
            if (days == null) errors.add(CREDIT_TERM_REQUIRED);
            else if (!CREDIT_TERM_DAYS.contains(days)) errors.add(CREDIT_TERM_INVALID);
            if (command.phone() == null && command.email() == null) errors.add(CONTACT_REQUIRED);
        } else if (days != null) {
            errors.add(CREDIT_TERM_NOT_ALLOWED);
        }

        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, String.join("; ", errors));
        }
        return command.withTaxId(taxId);
    }
}
