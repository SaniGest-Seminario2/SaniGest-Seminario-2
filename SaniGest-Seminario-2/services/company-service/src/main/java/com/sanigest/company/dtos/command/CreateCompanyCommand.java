package com.sanigest.company.dtos.command;

import jakarta.validation.constraints.*;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.validation.constraint.ValidCurrency;
import com.sanigest.validation.constraint.ValidEmail;

import java.util.Map;

/**
 * The document arrives normalized (digits only); its validity depends on the company type and
 * {@code CompanyTaxIdPolicy} checks it. {@code modules}: the ones turned on or off when registering; the rest have their
 * default.
 */
public record CreateCompanyCommand(
    @NotBlank(message = "required") @Size(max = 150, message = "maxCharacters(max=150)") String name,
    @NotBlank(message = "required") @Size(max = 150, message = "maxCharacters(max=150)") String legalName,
    @NotBlank(message = "required") String taxId,
    @NotNull(message = "required") CompanyType companyType,
    @NotNull(message = "required") EconomicActivity economicActivity,
    @NotBlank(message = "required") @ValidEmail @Size(max = 254, message = "maxCharacters(max=254)") String email,
    @NotBlank(message = "required") @Pattern(regexp = CreateCompanyCommand.AVAILABLE_COUNTRIES,
        message = "countryNotAvailable") String country,
    @NotBlank(message = "required") @Size(max = 100, message = "maxCharacters(max=100)") String province,
    @NotBlank(message = "required") @Size(max = 100, message = "maxCharacters(max=100)") String municipality,
    @NotBlank(message = "required") @ValidCurrency String currency,
    @Size(max = 255, message = "maxCharacters(max=255)") String address,
    @NotNull(message = "required") Map<CompanyModule, Boolean> modules
) {
    /** Only the Dominican Republic: taxes, numbering and documents follow its rules. */
    static final String AVAILABLE_COUNTRIES = "DO";
}
