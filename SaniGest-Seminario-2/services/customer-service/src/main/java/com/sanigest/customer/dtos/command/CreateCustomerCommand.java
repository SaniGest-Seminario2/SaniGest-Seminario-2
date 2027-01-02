package com.sanigest.customer.dtos.command;

import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.CustomerType;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;
import com.sanigest.validation.constraint.ValidEmail;
import com.sanigest.validation.format.DominicanPhone;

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
    @Positive(message = "positiveId")
    long companyId,

    @NotNull(message = "required")
    CustomerType customerType,

    @NotBlank(message = "required")
    @Size(max = 200, message = "maxCharacters(max=200)")
    String fullName,

    @Size(max = 20, message = "maxCharacters(max=20)")
    String taxId,

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
    String primaryPhone,

    @Size(max = 254, message = "maxCharacters(max=254)")
    @ValidEmail
    String email,

    @Pattern(regexp = DominicanPhone.PATTERN, message = DominicanPhone.MESSAGE)
    String secondaryPhone,

    @Size(max = 300, message = "maxCharacters(max=300)")
    String address,

    @Size(max = 100, message = "maxCharacters(max=100)")
    String province,

    @Size(max = 100, message = "maxCharacters(max=100)")
    String municipality,

    @NotBlank(message = "required")
    String country,

    @NotNull(message = "required")
    FiscalReceiptType fiscalReceiptType,

    @NotNull(message = "required")
    PaymentTerm paymentTerm,

    @NotNull(message = "required")
    CustomerCategory category,

    @NotNull(message = "required")
    CustomerStatus status,

    @Size(max = 1000, message = "maxCharacters(max=1000)")
    String notes
) {
    /** ISO 3166-1 alpha-2, like every country of a customer. */
    public static final String DEFAULT_COUNTRY = "DO";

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
