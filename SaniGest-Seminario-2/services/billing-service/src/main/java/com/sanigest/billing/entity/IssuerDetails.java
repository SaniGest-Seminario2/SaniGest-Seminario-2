package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * Lo que la DGII exige de la empresa en el documento impreso, además del nombre y el RNC, y su correo si eligió mostrarlo.
 * {@code null} sin valor.
 */
@Embeddable
public record IssuerDetails(
    @Column(name = "issuer_legal_name", length = 255) String legalName,
    @Column(name = "issuer_address", length = 500) String address,
    @Column(name = "issuer_municipality", length = 150) String municipality,
    @Column(name = "issuer_province", length = 150) String province,
    @Column(name = "issuer_email", length = 254) String email) {}
