package com.sanigest.purchasing.policy;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.validation.format.DominicanTaxId;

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

    static final String TAX_ID_REQUIRED = "taxId: required";
    static final String CATEGORY_REQUIRED = "category: required";
    static final String INVALID_TAX_ID = "taxId: invalidTaxId";
    static final String CREDIT_TERM_REQUIRED = "creditTermDays: requiredCreditTerm";
    static final String CREDIT_TERM_NOT_ALLOWED = "creditTermDays: creditTermNotAllowed";
    static final String CREDIT_TERM_INVALID = "creditTermDays: creditTermInvalid";

    static final String CONTACT_REQUIRED = "phone: contactRequiredForCredit";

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
