package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;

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
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * A company's supplier. It always belongs to a single {@code companyId}: every query must filter by it.
 * <p>
 * {@code taxId} is stored normalized (digits only) so that the unique index {@code (company_id, tax_id)} detects the
 * same document written with or without hyphens. {@code creditTermDays} is {@code null} with cash payment.
 * {@code createdBy} is User Service's internal UUID, never Keycloak's {@code sub}.
 */
@Entity
@Table(name = "suppliers")
public class Supplier {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "tax_id", length = 11)
    private String taxId;

    @Column(name = "contact_name", length = 150)
    private String contactName;

    @Column(length = 20)
    private String phone;

    @Column(length = 254)
    private String email;

    @Column(length = 300)
    private String address;

    @Enumerated(EnumType.STRING)
    @Column(name = "supply_type", nullable = false, length = 20)
    private SupplyType supplyType;

    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private SupplierCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_term", nullable = false, length = 20)
    private SupplierPaymentTerm paymentTerm;

    @Column(name = "credit_term_days")
    private Integer creditTermDays;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SupplierStatus status;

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

    protected Supplier() {}

    /** Creates a supplier from a command already validated and normalized by {@code SupplierPolicy}. */
    public static Supplier create(CreateSupplierCommand command, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var supplier = new Supplier();
        supplier.id = UUID.randomUUID();
        supplier.companyId = command.companyId();
        supplier.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        supplier.assign(command);
        return supplier;
    }

    /**
     * Replaces all the editable fields with values already validated and normalized by {@code SupplierPolicy}.
     * The company, the author and the creation date do not change. Hibernate raises the version only if some
     * value is different.
     */
    public void update(CreateSupplierCommand values) {
        if (values.companyId() != companyId) {
            throw new IllegalArgumentException("A supplier cannot change company");
        }
        assign(values);
    }

    private void assign(CreateSupplierCommand values) {
        name = values.name();
        taxId = values.taxId();
        contactName = values.contactName();
        phone = values.phone();
        email = values.email();
        address = values.address();
        supplyType = Objects.requireNonNull(values.supplyType(), "supplyType");
        category = values.category();
        paymentTerm = Objects.requireNonNull(values.paymentTerm(), "paymentTerm");
        creditTermDays = values.creditTermDays();
        status = Objects.requireNonNull(values.status(), "status");
        notes = values.notes();
    }

    /** PostgreSQL stores microseconds: truncating prevents a write's response from differing from the GET's. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PrePersist
    void onCreate() {
        Instant now = now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = now();
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getName() { return name; }
    public String getTaxId() { return taxId; }
    public String getContactName() { return contactName; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getAddress() { return address; }
    public SupplyType getSupplyType() { return supplyType; }
    public SupplierCategory getCategory() { return category; }
    public SupplierPaymentTerm getPaymentTerm() { return paymentTerm; }
    public Integer getCreditTermDays() { return creditTermDays; }
    public SupplierStatus getStatus() { return status; }
    public String getNotes() { return notes; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** Without contact data: an accidental log must not record document, email or phone number. */
    @Override
    public String toString() {
        return "Supplier[id=" + id + ", companyId=" + companyId + "]";
    }
}
