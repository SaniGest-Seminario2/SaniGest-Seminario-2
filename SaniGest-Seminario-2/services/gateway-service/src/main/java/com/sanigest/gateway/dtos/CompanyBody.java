package com.sanigest.gateway.dtos;

import com.sanigest.gateway.openapi.Values;

/** Company in REST responses. {@code ownerId} is the internal UUID of its owner; {@code country}, its ISO 3166-1 alpha-2 code. */
public record CompanyBody(
    long id,
    String name,
    String legalName,
    String taxId,
    @Values({"PERSONA_JURIDICA", "PERSONA_FISICA"}) String companyType,
    @Values({"COMERCIO", "SERVICIOS", "MANUFACTURA", "OTRO"}) String economicActivity,
    String email,
    String country,
    String province,
    String municipality,
    String currency,
    String address,
    String ownerId
) {}
