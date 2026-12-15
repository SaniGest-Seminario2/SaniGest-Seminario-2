package com.sanigest.company.entity;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pertenencia de un usuario a una empresa con un único rol empresarial.
 * <p>
 * {@code userId} es una referencia lógica al UUID interno de User Service:
 * no existe relación JPA ni foreign key hacia otra base de datos.
 */
@Entity
@Table(
    name = "company_memberships",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_company_memberships_company_user",
        columnNames = {"company_id", "user_id"}
    ),
    indexes = @Index(
        name = "idx_company_memberships_user_status",
        columnList = "user_id, status"
    )
)
public class CompanyMembership {

    /** Restricción única: un usuario tiene como máximo una membresía por empresa. */
    public static final String COMPANY_USER_UNIQUE_CONSTRAINT = "uk_company_memberships_company_user";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "company_id",
        nullable = false,
        updatable = false,
        foreignKey = @ForeignKey(name = "fk_company_memberships_company")
    )
    private Company company;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CompanyRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CompanyMembership() {}

    public CompanyMembership(Company company, UUID userId, CompanyRole role) {
        this.company = Objects.requireNonNull(company, "company");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.role = Objects.requireNonNull(role, "role");
        this.status = MembershipStatus.ACTIVE;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Company getCompany() { return company; }
    public UUID getUserId() { return userId; }
    public CompanyRole getRole() { return role; }
    public MembershipStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
