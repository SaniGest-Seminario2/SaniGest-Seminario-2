package com.sanigest.customer.dtos;

import com.sanigest.customer.enums.CustomerCategory;
import com.sanigest.customer.enums.CustomerStatus;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.FiscalReceiptType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.validation.DominicanPhone;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Creation of a customer. The form constraints are validated with Bean Validation; {@code CustomerPolicy} applies the
 * rules that combine fields (document according to the customer type and the receipt). The actor is not part of the
 * command: it comes from the JWT.
 * <p>
 * Optional texts already arrive as {@code null} when they are empty.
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

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
    String primaryPhone,

    @Size(max = 254, message = "Debe tener como máximo 254 caracteres")
    @ValidEmail
    String email,

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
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
    public static final String DEFAULT_COUNTRY = "República Dominicana";

    /** Copy with the document already normalized by the policy. */
    public CreateCustomerCommand withTaxId(String normalizedTaxId) {
        return new CreateCustomerCommand(companyId, customerType, fullName, normalizedTaxId, primaryPhone, email,
            secondaryPhone, address, province, municipality, country, fiscalReceiptType, paymentTerm, category, status,
            notes);
    }

    /** No personal data (document, email, phone numbers, address). */
    @Override
    public String toString() {
        return "CreateCustomerCommand[companyId=" + companyId + ", customerType=" + customerType + "]";
    }
}
