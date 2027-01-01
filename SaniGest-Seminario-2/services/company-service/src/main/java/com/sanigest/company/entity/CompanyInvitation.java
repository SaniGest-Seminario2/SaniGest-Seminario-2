package com.sanigest.company.entity;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * A company's invitation to an email address to join with a company role.
 * <p>
 * Model rules:
 * <ul>
 *   <li>It is not a membership: accepting an invitation does not create {@link CompanyMembership} here; the
 *       future acceptance use case will do so within its transaction.</li>
 *   <li>Only the token's SHA-256 hash is persisted, never the token. The {@code id} is independent of the
 *       token.</li>
 *   <li>{@code invitedBy}, {@code acceptedBy} and {@code revokedBy} are logical references to User Service's
 *       internal UUIDs, without a JPA relationship or foreign key.</li>
 *   <li>The OWNER role is not assigned by invitation.</li>
 *   <li>Effective expiry is decided with {@code expiresAt}, not only with the persisted status: an
 *       expired PENDING invitation is not acceptable.</li>
 *   <li>Dates come from outside (a {@link java.time.Clock}) so that the tests are deterministic;
 *       they are truncated to microseconds, PostgreSQL's precision.</li>
 * </ul>
 * Transitions only change the status: they query neither repositories nor other services and are not in
 * themselves an authorization.
 * <p>
 * The partial unique index of pending invitations and the CHECK constraints are in
 * the migrations, because Hibernate cannot express them.
 */
@Entity
@Table(
    name = "company_invitations",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_company_invitations_token_hash",
        columnNames = "token_hash"
    ),
    indexes = {
        // Lists per company (all or by status) sorted by date; it also serves the FK.
        @Index(name = "idx_company_invitations_company_status_created", columnList = "company_id, status, created_at"),
        // Batch lookup of expired pending invitations.
        @Index(name = "idx_company_invitations_status_expires", columnList = "status, expires_at")
    }
)
public class CompanyInvitation {

    /** Partial unique index: a single PENDING invitation per company and email. */
    public static final String PENDING_EMAIL_UNIQUE_INDEX = "uk_company_invitations_pending_email";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "company_id",
        nullable = false,
        updatable = false,
        foreignKey = @ForeignKey(name = "fk_company_invitations_company")
    )
    private Company company;

    @Column(nullable = false, updatable = false, length = EmailNormalizer.MAX_LENGTH)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private CompanyRole role;

    /** Hash of the CURRENT token. A resend replaces it: earlier tokens stop matching. */
    @Column(name = "token_hash", nullable = false, length = InvitationTokenGenerator.HASH_LENGTH)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvitationStatus status;

    @Column(name = "invited_by", nullable = false, updatable = false)
    private UUID invitedBy;

    @Column(name = "accepted_by")
    private UUID acceptedBy;

    @Column(name = "revoked_by")
    private UUID revokedBy;

    /** It is renewed on each resend (token rotation); it is never shortened below the creation. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Resends made; each one rotated the token. Default on the column for rows from before resending. */
    @Column(name = "resend_count", nullable = false, columnDefinition = "integer default 0")
    private int resendCount;

    /** Last delivery record (creation or resend). Null in earlier rows: it is interpreted as createdAt. */
    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    /** Recipient who declined it (internal UUID). Null except in DECLINED. */
    @Column(name = "declined_by")
    private UUID declinedBy;

    @Column(name = "declined_at")
    private Instant declinedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    protected CompanyInvitation() {}

    /**
     * Creates a PENDING invitation.
     *
     * @throws ServiceException INVALID_ARGUMENT if the email or the role are not valid (client data)
     * @throws NullPointerException / IllegalArgumentException if an internal value is invalid (company,
     * hash, inviter or dates): they are programming errors, not the client's
     */
    public CompanyInvitation(
        Company company,
        String email,
        CompanyRole role,
        String tokenHash,
        UUID invitedBy,
        Instant createdAt,
        Instant expiresAt
    ) {
        this.company = Objects.requireNonNull(company, "company");
        this.email = EmailNormalizer.normalize(email);
        this.role = requireInvitableRole(role);
        if (!InvitationTokenGenerator.isValidHash(tokenHash)) {
            throw new IllegalArgumentException("tokenHash must be a lowercase hexadecimal SHA-256");
        }
        this.tokenHash = tokenHash;
        this.invitedBy = Objects.requireNonNull(invitedBy, "invitedBy");
        this.createdAt = truncateToMicros(Objects.requireNonNull(createdAt, "createdAt"));
        this.expiresAt = truncateToMicros(Objects.requireNonNull(expiresAt, "expiresAt"));
        if (!this.expiresAt.isAfter(this.createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }
        this.updatedAt = this.createdAt;
        this.lastSentAt = this.createdAt;
        this.resendCount = 0;
        this.status = InvitationStatus.PENDING;
    }

    /**
     * Resend: valid PENDING → PENDING with a new token and a new validity. The previous hash disappears, so any
     * earlier link (including one that an old delivery event sends later) stops being valid.
     * An expired invitation is not reactivated: a new invitation is created.
     */
    public void rotateToken(String newTokenHash, Instant now, Instant newExpiresAt) {
        requirePendingAndCurrent(now);
        if (!InvitationTokenGenerator.isValidHash(newTokenHash)) {
            throw new IllegalArgumentException("tokenHash must be a lowercase hexadecimal SHA-256");
        }
        if (newTokenHash.equals(tokenHash)) {
            throw new IllegalArgumentException("The new token must be different from the previous one");
        }
        Instant at = truncateToMicros(now);
        Instant expiration = truncateToMicros(Objects.requireNonNull(newExpiresAt, "newExpiresAt"));
        if (!expiration.isAfter(at)) {
            throw new IllegalArgumentException("The new expiry must be after the resend");
        }
        this.tokenHash = newTokenHash;
        this.expiresAt = expiration;
        this.resendCount++;
        this.lastSentAt = at;
        this.updatedAt = at;
    }

    /**
     * Effective status for queries: an expired PENDING one is reported as EXPIRED even if the persisted status has
     * not been updated yet. Acceptance never depends on this value but on {@link #isAcceptable(Instant)}.
     */
    public InvitationStatus effectiveStatus(Instant now) {
        return status == InvitationStatus.PENDING && isExpired(now) ? InvitationStatus.EXPIRED : status;
    }

    /** Last delivery record; for rows from before resending, the creation. */
    public Instant getLastSentAt() {
        return lastSentAt != null ? lastSentAt : createdAt;
    }

    public int getResendCount() { return resendCount; }

    /** {@code true} if {@code now} reached or passed {@code expiresAt}, whatever the status. */
    public boolean isExpired(Instant now) {
        return !Objects.requireNonNull(now, "now").isBefore(expiresAt);
    }

    public boolean isPending() {
        return status == InvitationStatus.PENDING;
    }

    /** PENDING and not expired. A necessary, not sufficient, condition for accepting. */
    public boolean isAcceptable(Instant now) {
        return isPending() && !isExpired(now);
    }

    /**
     * PENDING → ACCEPTED. The application service must have validated first the token and that the
     * user's verified email matches the invitation's.
     */
    public void markAccepted(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = truncateToMicros(now);
        this.status = InvitationStatus.ACCEPTED;
        this.acceptedBy = userId;
        this.acceptedAt = at;
        this.updatedAt = at;
    }

    /** PENDING (valid) → REVOKED. The actor's permissions are validated in the use case. */
    public void markRevoked(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = truncateToMicros(now);
        this.status = InvitationStatus.REVOKED;
        this.revokedBy = userId;
        this.revokedAt = at;
        this.updatedAt = at;
    }

    /**
     * PENDING (valid) → DECLINED. The application service must have validated that the actor's current verified email
     * matches the invitation's.
     */
    public void markDeclined(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = truncateToMicros(now);
        this.status = InvitationStatus.DECLINED;
        this.declinedBy = userId;
        this.declinedAt = at;
        this.updatedAt = at;
    }

    /** Overdue PENDING → EXPIRED. */
    public void markExpired(Instant now) {
        requireNotTerminal();
        if (!isExpired(now)) {
            throw new InvitationStateException(Reason.NOT_EXPIRED);
        }
        this.status = InvitationStatus.EXPIRED;
        this.updatedAt = truncateToMicros(now);
    }

    private void requirePendingAndCurrent(Instant now) {
        requireNotTerminal();
        if (isExpired(now)) {
            throw new InvitationStateException(Reason.EXPIRED);
        }
    }

    private void requireNotTerminal() {
        switch (status) {
            case PENDING -> { }
            case ACCEPTED -> throw new InvitationStateException(Reason.ALREADY_ACCEPTED);
            case REVOKED -> throw new InvitationStateException(Reason.REVOKED);
            case EXPIRED -> throw new InvitationStateException(Reason.EXPIRED);
            case DECLINED -> throw new InvitationStateException(Reason.DECLINED);
        }
    }

    private static CompanyRole requireInvitableRole(CompanyRole role) {
        if (role == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "roleRequired");
        }
        if (role == CompanyRole.OWNER) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "ownerByInvitation");
        }
        return role;
    }

    private static Instant truncateToMicros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public Company getCompany() { return company; }
    public String getEmail() { return email; }
    public CompanyRole getRole() { return role; }
    public String getTokenHash() { return tokenHash; }
    public InvitationStatus getStatus() { return status; }
    public UUID getInvitedBy() { return invitedBy; }
    public UUID getAcceptedBy() { return acceptedBy; }
    public UUID getRevokedBy() { return revokedBy; }
    public UUID getDeclinedBy() { return declinedBy; }
    public Instant getDeclinedAt() { return declinedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    /** Without hash or email, so that an accidental log does not expose data. */
    @Override
    public String toString() {
        return "CompanyInvitation[id=" + id + ", status=" + status + ", role=" + role + "]";
    }
}
