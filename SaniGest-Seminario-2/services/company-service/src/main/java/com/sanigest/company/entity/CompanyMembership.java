package com.sanigest.company.entity;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pertenencia de un usuario a una empresa con un único rol empresarial.
 * <p>
 * {@code userId} es una referencia lógica al UUID interno de User Service:
 * no existe relación JPA ni foreign key hacia otra base de datos.
 * <p>
 * Máquina de estados (las transiciones no autorizan; eso lo hacen los casos de uso):
 * <pre>
 *   ACTIVE ──suspend──▶ SUSPENDED ──reactivate──▶ ACTIVE
 *   ACTIVE | SUSPENDED ──remove──▶ INACTIVE ──rejoin (invitación aceptada)──▶ ACTIVE
 * </pre>
 * La fila nunca se borra: INACTIVE conserva el historial y mantiene la unicidad {@code (company_id, user_id)}.
 * Suspender o dar de baja aquí no afecta a la cuenta global del usuario ni a sus membresías en otras empresas.
 * Un único OWNER por empresa (índice parcial {@code uk_company_memberships_single_owner}); cambia solo con
 * {@link #promoteToOwner()} / {@link #demoteFromOwner()} dentro de una transferencia.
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

    /** Cambia el rol de una membresía no INACTIVE. OWNER no se asigna ni se retira por aquí. */
    public void changeRole(CompanyRole newRole) {
        Objects.requireNonNull(newRole, "newRole");
        requireNot(MembershipStatus.INACTIVE, "La membresía no está activa en la empresa");
        if (newRole == CompanyRole.OWNER || role == CompanyRole.OWNER) {
            throw new IllegalStateException("El rol OWNER solo cambia mediante transferencia de propiedad");
        }
        this.role = newRole;
    }

    /** ACTIVE → SUSPENDED. */
    public void suspend() {
        if (status != MembershipStatus.ACTIVE) {
            throw invalidTransition("Solo se puede suspender una membresía activa");
        }
        requireNotOwner();
        this.status = MembershipStatus.SUSPENDED;
    }

    /** SUSPENDED → ACTIVE. */
    public void reactivate() {
        if (status != MembershipStatus.SUSPENDED) {
            throw invalidTransition("Solo se puede reactivar una membresía suspendida");
        }
        this.status = MembershipStatus.ACTIVE;
    }

    /** ACTIVE | SUSPENDED → INACTIVE (baja lógica). */
    public void remove() {
        requireNot(MembershipStatus.INACTIVE, "La membresía ya fue dada de baja");
        requireNotOwner();
        this.status = MembershipStatus.INACTIVE;
    }

    /** INACTIVE → ACTIVE con el rol de la invitación aceptada (reincorporación). */
    public void rejoin(CompanyRole invitationRole) {
        Objects.requireNonNull(invitationRole, "invitationRole");
        if (status != MembershipStatus.INACTIVE) {
            throw invalidTransition("Solo se reincorpora una membresía dada de baja");
        }
        if (invitationRole == CompanyRole.OWNER) {
            throw new IllegalStateException("El rol OWNER no se asigna mediante invitaciones");
        }
        this.role = invitationRole;
        this.status = MembershipStatus.ACTIVE;
    }

    /** Transferencia de propiedad: el OWNER saliente pasa a ADMIN. */
    public void demoteFromOwner() {
        if (role != CompanyRole.OWNER || status != MembershipStatus.ACTIVE) {
            throw new IllegalStateException("Solo el OWNER activo puede ceder la propiedad");
        }
        this.role = CompanyRole.ADMIN;
    }

    /** Transferencia de propiedad: un miembro ACTIVE (no OWNER) pasa a OWNER. */
    public void promoteToOwner() {
        if (status != MembershipStatus.ACTIVE) {
            throw invalidTransition("El nuevo propietario debe tener una membresía activa");
        }
        if (role == CompanyRole.OWNER) {
            throw new IllegalStateException("El miembro ya es OWNER");
        }
        this.role = CompanyRole.OWNER;
    }

    private void requireNotOwner() {
        if (role == CompanyRole.OWNER) {
            throw new IllegalStateException("La membresía OWNER no se suspende ni se da de baja");
        }
    }

    private void requireNot(MembershipStatus forbidden, String message) {
        if (status == forbidden) {
            throw invalidTransition(message);
        }
    }

    private static ServiceException invalidTransition(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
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

    /** Sin datos personales. */
    @Override
    public String toString() {
        return "CompanyMembership[id=" + id + ", role=" + role + ", status=" + status + "]";
    }
}
