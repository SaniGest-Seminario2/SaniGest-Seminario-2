package com.sanigest.purchasing.policy;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.validation.DominicanTaxId;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Reglas de negocio del alta y la edición que combinan varios campos. Sin Spring ni base de datos: es código puro y probado.
 * <ul>
 *   <li>El documento es opcional; si se informa, es una cédula (11 dígitos) o un RNC (9 dígitos) con dígito
 *       verificador válido. Un proveedor puede ser persona física o jurídica, así que se aceptan ambos.</li>
 *   <li>Crédito y Ambas exigen un plazo de 15, 30, 60 o 90 días; Contado no admite plazo (pantalla de proveedores:
 *       "No aplica").</li>
 * </ul>
 * Devuelve el comando con el documento normalizado (solo dígitos). Acumula los errores en el formato
 * {@code campo: mensaje; ...} de las respuestas de validación.
 */
public final class SupplierPolicy {

    public static final Set<Integer> CREDIT_TERM_DAYS = Set.of(15, 30, 60, 90);

    static final String INVALID_TAX_ID = "taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido";
    static final String CREDIT_TERM_REQUIRED = "creditTermDays: Es obligatorio cuando la condición de pago es a crédito";
    static final String CREDIT_TERM_NOT_ALLOWED = "creditTermDays: No aplica cuando la condición de pago es de contado";
    static final String CREDIT_TERM_INVALID = "creditTermDays: Debe ser 15, 30, 60 o 90 días";

    private SupplierPolicy() {}

    public static CreateSupplierCommand apply(CreateSupplierCommand command) {
        List<String> errors = new ArrayList<>();

        String taxId = DominicanTaxId.normalize(command.taxId());
        if (taxId != null && !DominicanTaxId.isValid(taxId)) {
            errors.add(INVALID_TAX_ID);
        }

        Integer days = command.creditTermDays();
        if (command.paymentTerm().requiresCreditTerm()) {
            if (days == null) errors.add(CREDIT_TERM_REQUIRED);
            else if (!CREDIT_TERM_DAYS.contains(days)) errors.add(CREDIT_TERM_INVALID);
        } else if (days != null) {
            errors.add(CREDIT_TERM_NOT_ALLOWED);
        }

        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, String.join("; ", errors));
        }
        return command.withTaxId(taxId);
    }
}
