package com.sanigest.customer.entity;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.enums.CustomerCategory;
import com.sanigest.customer.enums.CustomerStatus;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.FiscalReceiptType;
import com.sanigest.customer.enums.PaymentTerm;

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
 * Cliente de una empresa. Pertenece siempre a un único {@code companyId}: toda consulta debe filtrar por él.
 * <p>
 * {@code taxId} se guarda normalizado (solo dígitos) para que el índice único {@code (company_id, tax_id)} detecte el
 * mismo documento escrito con o sin guiones. {@code createdBy} es el UUID interno de User Service, nunca el
 * {@code sub} de Keycloak.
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

    @Column(nullable = false, length = 100)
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

    /** Crea un cliente a partir de un comando ya validado y normalizado por {@code CustomerPolicy}. */
    public static Customer create(CreateCustomerCommand command, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var customer = new Customer();
        customer.id = UUID.randomUUID();
        customer.companyId = command.companyId();
        customer.customerType = Objects.requireNonNull(command.customerType(), "customerType");
        customer.fullName = command.fullName();
        customer.taxId = command.taxId();
        customer.primaryPhone = command.primaryPhone();
        customer.email = command.email();
        customer.secondaryPhone = command.secondaryPhone();
        customer.address = command.address();
        customer.province = command.province();
        customer.municipality = command.municipality();
        customer.country = command.country();
        customer.fiscalReceiptType = command.fiscalReceiptType();
        customer.paymentTerm = command.paymentTerm();
        customer.category = command.category();
        customer.status = command.status();
        customer.notes = command.notes();
        customer.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        return customer;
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

    /** Sin datos personales: un log accidental no debe registrar documento, correo ni teléfonos. */
    @Override
    public String toString() {
        return "Customer[id=" + id + ", companyId=" + companyId + "]";
    }
}
