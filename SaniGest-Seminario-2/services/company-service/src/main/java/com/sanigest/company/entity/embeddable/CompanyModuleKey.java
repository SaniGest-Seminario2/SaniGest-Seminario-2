package com.sanigest.company.entity.embeddable;

import com.sanigest.company.enums.type.CompanyModule;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.io.Serializable;

/** One row per company and module. */
@Embeddable
public record CompanyModuleKey(
    @Column(name = "company_id") Long companyId,
    @Enumerated(EnumType.STRING) @Column(name = "module", length = 30) CompanyModule module
) implements Serializable {}
