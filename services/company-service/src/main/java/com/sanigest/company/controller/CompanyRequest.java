package com.sanigest.company.controller;

import com.sanigest.company.dtos.CompanyType;
import com.sanigest.company.dtos.EconomicActivity;
import jakarta.validation.constraints.*;

public record CompanyRequest(
    @NotBlank @Size(max = 150) String name,
    @NotBlank @Size(max = 150) String legalName,
    @NotBlank @Pattern(regexp = "[0-9]{9}|[0-9]{11}", message = "Debe contener 9 o 11 dígitos, sin guiones") String taxId,
    @NotNull CompanyType companyType,
    @NotNull EconomicActivity economicActivity,
    @NotBlank @Email @Size(max = 254) String email,
    @NotBlank @Size(max = 100) String province,
    @NotBlank @Size(max = 100) String municipality,
    @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "Debe ser un código de tres letras mayúsculas, por ejemplo DOP") String currency,
    @NotBlank @Size(max = 255) String address
) {}
