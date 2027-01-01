package com.sanigest.gateway.dtos.invoice;

import org.jspecify.annotations.Nullable;

/** What the DGII requires of the company on the printed document, besides the name and the RNC. {@code null} without a value. */
public record IssuerDetailsBody(
    @Nullable String legalName,
    @Nullable String address,
    @Nullable String municipality,
    @Nullable String province,
    @Nullable String email
) {}
