package com.sanigest.company.entity;

import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.type.CompanyType;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "companies")
public class Company {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 150) private String name;
    @Column(nullable = false, length = 150) private String legalName;
    @Column(nullable = false, length = 11) private String taxId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private CompanyType companyType;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private EconomicActivity economicActivity;
    @Column(nullable = false, length = 254) private String email;
    /** ISO 3166-1 alpha-2. It decides the language the company starts with and never changes. */
    @Column(nullable = false, updatable = false, length = 2) private String country;
    @Column(nullable = false, length = 100) private String province;
    @Column(nullable = false, length = 100) private String municipality;
    @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false, length = 255) private String address;
    /**
     * The owner's internal UUID (User Service), as text. Companies from before memberships may keep Keycloak's
     * {@code sub}: it is not reinterpreted as an internal identifier. Roles are governed by CompanyMembership, not
     * by this field: it is a projection of the current OWNER that is updated in {@code TransferOwnership}'s same
     * transaction.
     */
    @Column(nullable = false) private String ownerId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    protected Company() {}
    public Company(String name, String legalName, String taxId, CompanyType companyType, EconomicActivity economicActivity, String email, String country, String province, String municipality, String currency, String address, UUID ownerId) {
        this.name = name; this.legalName = legalName; this.taxId = taxId; this.companyType = companyType; this.economicActivity = economicActivity; this.email = email; this.country = country; this.province = province; this.municipality = municipality; this.currency = currency; this.address = address;
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId").toString();
    }
    /** Projection of the current OWNER; the authority is the OWNER membership, which changes in the same transaction. */
    public void changeOwner(UUID newOwnerId) {
        this.ownerId = Objects.requireNonNull(newOwnerId, "newOwnerId").toString();
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getLegalName() { return legalName; }
    public String getTaxId() { return taxId; }
    public CompanyType getCompanyType() { return companyType; }
    public EconomicActivity getEconomicActivity() { return economicActivity; }
    public String getEmail() { return email; }
    public String getCountry() { return country; }
    public String getProvince() { return province; }
    public String getMunicipality() { return municipality; }
    public String getCurrency() { return currency; }
    public String getAddress() { return address; }
    public String getOwnerId() { return ownerId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
