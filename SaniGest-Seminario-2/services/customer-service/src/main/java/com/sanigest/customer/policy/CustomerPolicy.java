package com.sanigest.customer.policy;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.DominicanTaxId;

/**
 * Reglas de negocio del alta que combinan varios campos. Sin Spring ni base de datos: es código puro y probado.
 * <ul>
 *   <li>Persona jurídica: el documento, si se informa, es un RNC válido (9 dígitos).</li>
 *   <li>Persona física: cédula (11 dígitos) o RNC (9 dígitos) válidos; una persona física puede estar inscrita en el
 *       RNC.</li>
 *   <li>Los comprobantes B01, B14 y B15 identifican al adquiriente: exigen documento.</li>
 *   <li>Crédito y Ambas exigen teléfono o correo: sin contacto no se puede cobrar. Con Contado son opcionales.</li>
 * </ul>
 * Devuelve el comando con el documento normalizado (solo dígitos). Los errores usan el formato
 * {@code campo: mensaje} de las respuestas de validación.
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
