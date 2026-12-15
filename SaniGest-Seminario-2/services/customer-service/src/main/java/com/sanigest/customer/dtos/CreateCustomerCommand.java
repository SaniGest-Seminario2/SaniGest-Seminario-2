package com.sanigest.customer.dtos;

import com.sanigest.customer.enums.CustomerCategory;
import com.sanigest.customer.enums.CustomerStatus;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.FiscalReceiptType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Alta de un cliente. Las restricciones de forma se validan con Bean Validation; las reglas que combinan campos
 * (documento según el tipo de cliente y el comprobante) las aplica {@code CustomerPolicy}. El actor no forma parte del
 * comando: sale del JWT.
 * <p>
 * Los textos opcionales llegan ya como {@code null} cuando están vacíos.
 */
public record CreateCustomerCommand(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @NotNull(message = "Es obligatorio")
    CustomerType customerType,

    @NotBlank(message = "Es obligatorio")
    @Size(max = 200, message = "Debe tener como máximo 200 caracteres")
    String fullName,

    @Size(max = 20, message = "Debe tener como máximo 20 caracteres")
    String taxId,

    @Pattern(regexp = PHONE_PATTERN, message = PHONE_MESSAGE)
    String primaryPhone,

    @Size(max = 254, message = "Debe tener como máximo 254 caracteres")
    @ValidEmail
    String email,

    @Pattern(regexp = PHONE_PATTERN, message = PHONE_MESSAGE)
    String secondaryPhone,

    @Size(max = 300, message = "Debe tener como máximo 300 caracteres")
    String address,

    @Size(max = 100, message = "Debe tener como máximo 100 caracteres")
    String province,

    @Size(max = 100, message = "Debe tener como máximo 100 caracteres")
    String municipality,

    @NotBlank(message = "Es obligatorio")
    @Size(max = 100, message = "Debe tener como máximo 100 caracteres")
    String country,

    @NotNull(message = "Es obligatorio")
    FiscalReceiptType fiscalReceiptType,

    @NotNull(message = "Es obligatorio")
    PaymentTerm paymentTerm,

    @NotNull(message = "Es obligatorio")
    CustomerCategory category,

    @NotNull(message = "Es obligatorio")
    CustomerStatus status,

    @Size(max = 1000, message = "Debe tener como máximo 1000 caracteres")
    String notes
) {
    /** {@code +} opcional, área opcional entre paréntesis ({@code (829) 555-9876}) y separadores comunes; 7 a 20 caracteres. */
    public static final String PHONE_PATTERN = "\\+?\\(?[0-9][0-9 ()\\-]{6,18}";
    public static final String PHONE_MESSAGE = "Debe ser un teléfono válido (7 a 20 dígitos, +, espacios, guiones o paréntesis)";
    public static final String DEFAULT_COUNTRY = "República Dominicana";

    /** Copia con el documento ya normalizado por la política. */
    public CreateCustomerCommand withTaxId(String normalizedTaxId) {
        return new CreateCustomerCommand(companyId, customerType, fullName, normalizedTaxId, primaryPhone, email,
            secondaryPhone, address, province, municipality, country, fiscalReceiptType, paymentTerm, category, status,
            notes);
    }

    /** Sin datos personales (documento, correo, teléfonos, dirección). */
    @Override
    public String toString() {
        return "CreateCustomerCommand[companyId=" + companyId + ", customerType=" + customerType + "]";
    }
}
