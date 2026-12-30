package com.sanigest.company.dtos;

import jakarta.validation.constraints.*;
import com.sanigest.validation.ValidEmail;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.validation.ValidCurrency;

/**
 * The document arrives normalized (digits only); its validity depends on the company type and
 * {@code CompanyTaxIdPolicy} checks it.
 */
public record CompanyRequest(
    @NotBlank(message = "Es obligatorio") @Size(max = 150, message = "Debe tener como máximo 150 caracteres") String name,
    @NotBlank(message = "Es obligatorio") @Size(max = 150, message = "Debe tener como máximo 150 caracteres") String legalName,
    @NotBlank(message = "Es obligatorio") String taxId,
    @NotNull(message = "Es obligatorio") CompanyType companyType,
    @NotNull(message = "Es obligatorio") EconomicActivity economicActivity,
    @NotBlank(message = "Es obligatorio") @ValidEmail @Size(max = 254, message = "Debe tener como máximo 254 caracteres") String email,
    @NotBlank(message = "Es obligatorio") @Size(max = 100, message = "Debe tener como máximo 100 caracteres") String province,
    @NotBlank(message = "Es obligatorio") @Size(max = 100, message = "Debe tener como máximo 100 caracteres") String municipality,
    @NotBlank(message = "Es obligatorio") @ValidCurrency String currency,
    @Size(max = 255, message = "Debe tener como máximo 255 caracteres") String address
) {}
