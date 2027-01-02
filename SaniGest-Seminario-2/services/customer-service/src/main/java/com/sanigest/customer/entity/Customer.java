package com.sanigest.customer.entity;

import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.CustomerType;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A company's customer. It always belongs to a single {@code companyId}: every query must filter by it.
 * <p>
 * {@code taxId} is stored normalized (digits only) so that the unique index {@code (company_id, tax_id)} detects the
 * same document written with or without hyphens. {@code createdBy} is User Service's internal UUID, never Keycloak's
 * {@code sub}.
 */
@Entity
@Table(name = "customers")
public class Customer {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "customer_type", nullable = false, length = 20)
    private CustomerType customerType;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Column(name = "tax_id", length = 11)
    private String taxId;

    @Column(name = "primary_phone", length = 20)
    private String primaryPhone;

    @Column(length = 254)
    private String email;

    @Column(name = "secondary_phone", length = 20)
    private String secondaryPhone;

    @Column(length = 300)
    private String address;

    @Column(length = 100)
    private String province;

    @Column(length = 100)
    private String municipality;

    /** ISO 3166-1 alpha-2. */
    @Column(nullable = false, length = 2)
    private String country;

    @Enumerated(EnumType.STRING)
    @Column(name = "fiscal_receipt_type", nullable = false, length = 20)
    private FiscalReceiptType fiscalReceiptType;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_term", nullable = false, length = 20)
    private PaymentTerm paymentTerm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CustomerCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CustomerStatus status;

    @Column(length = 1000)
    private String notes;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Customer() {}

    /** Creates a customer from a command already validated and normalized by {@code CustomerPolicy}. */
    public static Customer create(CreateCustomerCommand command, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var customer = new Customer();
        customer.id = UUID.randomUUID();
        customer.companyId = command.companyId();
        customer.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        customer.update(command);
        return customer;
    }

    /** Replaces all the editable fields with those of an already validated command; the company and the authorship do not change. */
    public void update(CreateCustomerCommand values) {
        customerType = Objects.requireNonNull(values.customerType(), "customerType");
        fullName = values.fullName();
        taxId = values.taxId();
        primaryPhone = values.primaryPhone();
        email = values.email();
        secondaryPhone = values.secondaryPhone();
        address = values.address();
        province = values.province();
        municipality = values.municipality();
        country = values.country();
        fiscalReceiptType = values.fiscalReceiptType();
        paymentTerm = values.paymentTerm();
        category = values.category();
        status = values.status();
        notes = values.notes();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public CustomerType getCustomerType() { return customerType; }
    public String getFullName() { return fullName; }
    public String getTaxId() { return taxId; }
    public String getPrimaryPhone() { return primaryPhone; }
    public String getEmail() { return email; }
    public String getSecondaryPhone() { return secondaryPhone; }
    public String getAddress() { return address; }
    public String getProvince() { return province; }
    public String getMunicipality() { return municipality; }
    public String getCountry() { return country; }
    public FiscalReceiptType getFiscalReceiptType() { return fiscalReceiptType; }
    public PaymentTerm getPaymentTerm() { return paymentTerm; }
    public CustomerCategory getCategory() { return category; }
    public CustomerStatus getStatus() { return status; }
    public String getNotes() { return notes; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** No personal data: an accidental log must not record document, email or phone numbers. */
    @Override
    public String toString() {
        return "Customer[id=" + id + ", companyId=" + companyId + "]";
    }
}
