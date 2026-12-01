package com.sanigest.company.entity;

import com.sanigest.company.dtos.CompanyType;
import com.sanigest.company.dtos.EconomicActivity;
import jakarta.persistence.*;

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
    @Column(nullable = false, length = 100) private String province;
    @Column(nullable = false, length = 100) private String municipality;
    @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false, length = 255) private String address;
    @Column(nullable = false, updatable = false) private String ownerId;

    protected Company() {}
    public Company(String name, String legalName, String taxId, CompanyType companyType, EconomicActivity economicActivity, String email, String province, String municipality, String currency, String address, String ownerId) {
        this.name = name; this.legalName = legalName; this.taxId = taxId; this.companyType = companyType; this.economicActivity = economicActivity; this.email = email; this.province = province; this.municipality = municipality; this.currency = currency; this.address = address; this.ownerId = ownerId;
    }
    public Long getId() { return id; }
    public String getName() { return name; }
    public String getLegalName() { return legalName; }
    public String getTaxId() { return taxId; }
    public CompanyType getCompanyType() { return companyType; }
    public EconomicActivity getEconomicActivity() { return economicActivity; }
    public String getEmail() { return email; }
    public String getProvince() { return province; }
    public String getMunicipality() { return municipality; }
    public String getCurrency() { return currency; }
    public String getAddress() { return address; }
    public String getOwnerId() { return ownerId; }
}
