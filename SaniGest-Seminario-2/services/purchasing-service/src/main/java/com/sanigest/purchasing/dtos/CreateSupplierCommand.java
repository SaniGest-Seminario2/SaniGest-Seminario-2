package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.SupplierCategory;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.enums.SupplyType;
import com.sanigest.validation.DominicanPhone;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Creation of a supplier. The form constraints are validated with Bean Validation; the rules that combine fields
 * (document and credit days according to the payment term) are applied by {@code SupplierPolicy}. The actor is not
 * part of the command: it comes from the JWT.
 * <p>
 * Optional texts already arrive as {@code null} when they are empty; {@code category} and {@code creditTermDays} are
 * {@code null} when not reported.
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

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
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
    /** Copy with the document already normalized by the policy. */
    public CreateSupplierCommand withTaxId(String normalizedTaxId) {
        return new CreateSupplierCommand(companyId, name, normalizedTaxId, contactName, phone, email, address,
            supplyType, category, paymentTerm, creditTermDays, status, notes);
    }

    /** Without contact data (document, person, email, phone number, address). */
    @Override
    public String toString() {
        return "CreateSupplierCommand[companyId=" + companyId + ", paymentTerm=" + paymentTerm + "]";
    }
}
