package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.SupplierCategory;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.enums.SupplyType;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Alta de un proveedor. Las restricciones de forma se validan con Bean Validation; las reglas que combinan campos
 * (documento y plazo de crédito según la condición de pago) las aplica {@code SupplierPolicy}. El actor no forma parte
 * del comando: sale del JWT.
 * <p>
 * Los textos opcionales llegan ya como {@code null} cuando están vacíos; {@code category} y {@code creditTermDays}
 * son {@code null} cuando no se informan.
 */
public record CreateSupplierCommand(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @NotBlank(message = "Es obligatorio")
    @Size(max = 200, message = "Debe tener como máximo 200 caracteres")
    String name,

    @Size(max = 20, message = "Debe tener como máximo 20 caracteres")
    String taxId,

    @Size(max = 150, message = "Debe tener como máximo 150 caracteres")
    String contactName,

    @Pattern(regexp = PHONE_PATTERN, message = PHONE_MESSAGE)
    String phone,

    @Size(max = 254, message = "Debe tener como máximo 254 caracteres")
    @ValidEmail
    String email,

    @Size(max = 300, message = "Debe tener como máximo 300 caracteres")
    String address,

    @NotNull(message = "Es obligatorio")
    SupplyType supplyType,

    SupplierCategory category,

    @NotNull(message = "Es obligatorio")
    SupplierPaymentTerm paymentTerm,

    Integer creditTermDays,

    @NotNull(message = "Es obligatorio")
    SupplierStatus status,

    @Size(max = 1000, message = "Debe tener como máximo 1000 caracteres")
    String notes
) {
    /** Mismo formato que los teléfonos de clientes: {@code +} y área entre paréntesis opcionales; 7 a 20 caracteres. */
    public static final String PHONE_PATTERN = "\\+?\\(?[0-9][0-9 ()\\-]{6,18}";
    public static final String PHONE_MESSAGE = "Debe ser un teléfono válido (7 a 20 dígitos, +, espacios, guiones o paréntesis)";

    /** Copia con el documento ya normalizado por la política. */
    public CreateSupplierCommand withTaxId(String normalizedTaxId) {
        return new CreateSupplierCommand(companyId, name, normalizedTaxId, contactName, phone, email, address,
            supplyType, category, paymentTerm, creditTermDays, status, notes);
    }

    /** Sin datos de contacto (documento, persona, correo, teléfono, dirección). */
    @Override
    public String toString() {
        return "CreateSupplierCommand[companyId=" + companyId + ", paymentTerm=" + paymentTerm + "]";
    }
}
