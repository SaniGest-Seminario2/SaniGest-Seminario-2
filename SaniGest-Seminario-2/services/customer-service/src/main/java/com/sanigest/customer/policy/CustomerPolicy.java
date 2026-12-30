package com.sanigest.customer.policy;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.DominicanTaxId;

/**
 * Business rules of creation that combine several fields. No Spring or database: it is pure, tested code.
 * <ul>
 *   <li>Legal entity: the document, if given, is a valid RNC (9 digits).</li>
 *   <li>Natural person: valid national ID (11 digits) or RNC (9 digits); a natural person may be registered in the
 *       RNC.</li>
 *   <li>Receipts B01, B14 and B15 identify the buyer: they require a document.</li>
 *   <li>Crédito and Ambas require a phone number or email: without a contact it is not possible to collect. With
 *   Contado they are optional.</li>
 * </ul>
 * It returns the command with the document normalized (digits only). The errors use the {@code campo: mensaje}
 * format of the validation responses.
 */
public final class CustomerPolicy {

    private CustomerPolicy() {}

    public static CreateCustomerCommand apply(CreateCustomerCommand command) {
        if (command.paymentTerm() != PaymentTerm.CASH && command.primaryPhone() == null && command.email() == null) {
            throw invalid("primaryPhone: Con crédito, indica un teléfono o un correo");
        }
        String taxId = DominicanTaxId.normalize(command.taxId());

        if (taxId == null) {
            if (command.fiscalReceiptType().requiresTaxId()) {
                throw invalid("taxId: Es obligatorio para el comprobante " + command.fiscalReceiptType().series());
            }
            return command.withTaxId(null);
        }

        boolean valid = command.customerType() == CustomerType.LEGAL_ENTITY
            ? DominicanTaxId.isValidRnc(taxId)
            : DominicanTaxId.isValid(taxId);
        if (!valid) {
            throw invalid(command.customerType() == CustomerType.LEGAL_ENTITY
                ? "taxId: Debe ser un RNC válido (9 dígitos)"
                : "taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido");
        }
        return command.withTaxId(taxId);
    }

    private static ServiceException invalid(String details) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, details);
    }
}
