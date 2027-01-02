package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;
import com.sanigest.validation.constraint.ValidEmail;
import com.sanigest.validation.format.DominicanPhone;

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
    @Positive(message = "positiveId")
    long companyId,

    @NotBlank(message = "required")
    @Size(max = 200, message = "maxCharacters(max=200)")
    String name,

    @Size(max = 20, message = "maxCharacters(max=20)")
    String taxId,

    @Size(max = 150, message = "maxCharacters(max=150)")
    String contactName,

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
    String phone,

    @Size(max = 254, message = "maxCharacters(max=254)")
    @ValidEmail
    String email,

    @Size(max = 300, message = "maxCharacters(max=300)")
    String address,

    @NotNull(message = "required")
    SupplyType supplyType,

    SupplierCategory category,

    @NotNull(message = "required")
    SupplierPaymentTerm paymentTerm,

    Integer creditTermDays,

    @NotNull(message = "required")
    SupplierStatus status,

    @Size(max = 1000, message = "maxCharacters(max=1000)")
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
