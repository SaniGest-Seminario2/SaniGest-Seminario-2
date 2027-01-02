package com.sanigest.company.entity;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A user's membership in a company with a single company role.
 * <p>
 * {@code userId} is a logical reference to User Service's internal UUID:
 * there is no JPA relationship or foreign key to another database.
 * <p>
 * State machine (transitions do not authorize; the use cases do that):
 * <pre>
 *   ACTIVE ──suspend──▶ SUSPENDED ──reactivate──▶ ACTIVE
 *   ACTIVE | SUSPENDED ──remove──▶ INACTIVE ──rejoin (accepted invitation)──▶ ACTIVE
 * </pre>
 * The row is never deleted: INACTIVE keeps the history and maintains the uniqueness of
 * {@code (company_id, user_id)}.
 * Suspending or removing here does not affect the user's global account or their memberships in other
 * companies.
 * A single OWNER per company (partial index {@code uk_company_memberships_single_owner}); it only changes with
 * {@link #promoteToOwner()} / {@link #demoteFromOwner()} within a transfer.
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

    /** Unique constraint: a user has at most one membership per company. */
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

    /** Changes the role of a membership that is not INACTIVE. OWNER is neither assigned nor removed here. */
    public void changeRole(CompanyRole newRole) {
        Objects.requireNonNull(newRole, "newRole");
        requireNot(MembershipStatus.INACTIVE, "The membership is not active in the company");
        if (newRole == CompanyRole.OWNER || role == CompanyRole.OWNER) {
            throw new IllegalStateException("The OWNER role only changes through an ownership transfer");
        }
        this.role = newRole;
    }

    /** ACTIVE → SUSPENDED. */
    public void suspend() {
        if (status != MembershipStatus.ACTIVE) {
            throw invalidTransition("Only an active membership can be suspended");
        }
        requireNotOwner();
        this.status = MembershipStatus.SUSPENDED;
    }

    /** SUSPENDED → ACTIVE. */
    public void reactivate() {
        if (status != MembershipStatus.SUSPENDED) {
            throw invalidTransition("Only a suspended membership can be reactivated");
        }
        this.status = MembershipStatus.ACTIVE;
    }

    /** ACTIVE | SUSPENDED → INACTIVE (soft removal). */
    public void remove() {
        requireNot(MembershipStatus.INACTIVE, "The membership was already removed");
        requireNotOwner();
        this.status = MembershipStatus.INACTIVE;
    }

    /** INACTIVE → ACTIVE with the accepted invitation's role (rejoining). */
    public void rejoin(CompanyRole invitationRole) {
        Objects.requireNonNull(invitationRole, "invitationRole");
        if (status != MembershipStatus.INACTIVE) {
            throw invalidTransition("Only a removed membership can be reinstated");
        }
        if (invitationRole == CompanyRole.OWNER) {
            throw new IllegalStateException("The OWNER role is not assigned through invitations");
        }
        this.role = invitationRole;
        this.status = MembershipStatus.ACTIVE;
    }

    /** Ownership transfer: the outgoing OWNER becomes ADMIN. */
    public void demoteFromOwner() {
        if (role != CompanyRole.OWNER || status != MembershipStatus.ACTIVE) {
            throw new IllegalStateException("Only the active OWNER can hand over the ownership");
        }
        this.role = CompanyRole.ADMIN;
    }

    /** Ownership transfer: an ACTIVE member (not OWNER) becomes OWNER. */
    public void promoteToOwner() {
        if (status != MembershipStatus.ACTIVE) {
            throw invalidTransition("The new owner must have an active membership");
        }
        if (role == CompanyRole.OWNER) {
            throw new IllegalStateException("The member is already OWNER");
        }
        this.role = CompanyRole.OWNER;
    }

    private void requireNotOwner() {
        if (role == CompanyRole.OWNER) {
            throw new IllegalStateException("The OWNER membership is neither suspended nor removed");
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

    /** No personal data. */
    @Override
    public String toString() {
        return "CompanyMembership[id=" + id + ", role=" + role + ", status=" + status + "]";
    }
}
