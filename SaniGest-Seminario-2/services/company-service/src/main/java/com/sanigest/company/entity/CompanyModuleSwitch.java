package com.sanigest.company.entity;

import com.sanigest.company.entity.embeddable.CompanyModuleKey;
import com.sanigest.company.enums.type.CompanyModule;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A module that the company turned on or off. Without a row, the module has its default. */
@Entity
@Table(name = "company_modules")
public class CompanyModuleSwitch {

    @EmbeddedId
    private CompanyModuleKey key;

    @Column(nullable = false)
    private boolean enabled;

    /** Internal UUID (User Service) of whoever switched it last. */
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CompanyModuleSwitch() {}

    public CompanyModuleSwitch(Long companyId, CompanyModule module, boolean enabled, UUID actorId, Instant at) {
        this.key = new CompanyModuleKey(Objects.requireNonNull(companyId, "companyId"), Objects.requireNonNull(module, "module"));
        this.enabled = enabled;
        this.updatedBy = Objects.requireNonNull(actorId, "actorId");
        this.updatedAt = Objects.requireNonNull(at, "at");
    }

    public CompanyModule getModule() { return key.module(); }
    public boolean isEnabled() { return enabled; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
