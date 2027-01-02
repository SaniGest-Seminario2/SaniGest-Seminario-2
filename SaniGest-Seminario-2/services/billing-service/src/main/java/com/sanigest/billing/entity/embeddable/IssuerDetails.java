package com.sanigest.billing.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * What the DGII requires of the company on the printed document, besides the name and the RNC, and its email if it chose
 * to show it. {@code null} without a value.
 */
@Embeddable
public record IssuerDetails(
    @Column(name = "issuer_legal_name", length = 255) String legalName,
    @Column(name = "issuer_address", length = 500) String address,
    @Column(name = "issuer_municipality", length = 150) String municipality,
    @Column(name = "issuer_province", length = 150) String province,
    @Column(name = "issuer_email", length = 254) String email) {}
