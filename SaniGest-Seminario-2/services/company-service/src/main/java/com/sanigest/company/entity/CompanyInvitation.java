package com.sanigest.company.entity;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Invitación de una empresa a una dirección de correo para unirse con un rol empresarial.
 * <p>
 * Reglas del modelo:
 * <ul>
 *   <li>No es una membresía: aceptar una invitación no crea {@link CompanyMembership} aquí; lo hará el
 *       futuro caso de uso de aceptación dentro de su transacción.</li>
 *   <li>Solo se persiste el hash SHA-256 del token, nunca el token. El {@code id} es independiente del
 *       token.</li>
 *   <li>{@code invitedBy}, {@code acceptedBy} y {@code revokedBy} son referencias lógicas a UUID internos de
 *       User Service, sin relación JPA ni foreign key.</li>
 *   <li>El rol OWNER no se asigna por invitación.</li>
 *   <li>La expiración efectiva se decide con {@code expiresAt}, no solo con el estado persistido: una
 *       invitación PENDING vencida no es aceptable.</li>
 *   <li>Las fechas llegan desde fuera (un {@link java.time.Clock}) para que las pruebas sean deterministas;
 *       se truncan a microsegundos, la precisión de PostgreSQL.</li>
 * </ul>
 * Las transiciones solo cambian el estado: no consultan repositorios ni otros servicios y no constituyen
 * por sí solas una autorización.
 * <p>
 * El índice único parcial de invitaciones pendientes y las restricciones CHECK están en
 * {@code db/company-invitations.sql}, porque Hibernate no puede expresarlos.
 */
@Entity
@Table(
    name = "company_invitations",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_company_invitations_token_hash",
        columnNames = "token_hash"
    ),
    indexes = {
        // Listados por empresa (todas o por estado) ordenados por fecha; también sirve a la FK.
        @Index(name = "idx_company_invitations_company_status_created", columnList = "company_id, status, created_at"),
        // Búsqueda por lotes de invitaciones pendientes vencidas.
        @Index(name = "idx_company_invitations_status_expires", columnList = "status, expires_at")
    }
)
public class CompanyInvitation {

    /** Índice único parcial (db/company-invitations.sql): una sola invitación PENDING por empresa y correo. */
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

    /** Hash del token VIGENTE. Un reenvío lo reemplaza: los tokens anteriores dejan de coincidir. */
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

    /** Se renueva en cada reenvío (rotación del token); nunca se acorta por debajo de la creación. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Reenvíos realizados; cada uno rotó el token. Default en la columna para filas anteriores al reenvío. */
    @Column(name = "resend_count", nullable = false, columnDefinition = "integer default 0")
    private int resendCount;

    /** Último registro de entrega (creación o reenvío). Nulo en filas anteriores: se interpreta como createdAt. */
    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    /** Destinatario que la rechazó (UUID interno). Nulo salvo en DECLINED. */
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
     * Crea una invitación PENDING.
     *
     * @throws ServiceException INVALID_ARGUMENT si el correo o el rol no son válidos (datos del cliente)
     * @throws NullPointerException / IllegalArgumentException si un dato interno es inválido (empresa,
     *         hash, invitador o fechas): son errores de programación, no del cliente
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
            throw new IllegalArgumentException("tokenHash debe ser un SHA-256 hexadecimal en minúsculas");
        }
        this.tokenHash = tokenHash;
        this.invitedBy = Objects.requireNonNull(invitedBy, "invitedBy");
        this.createdAt = micros(Objects.requireNonNull(createdAt, "createdAt"));
        this.expiresAt = micros(Objects.requireNonNull(expiresAt, "expiresAt"));
        if (!this.expiresAt.isAfter(this.createdAt)) {
            throw new IllegalArgumentException("expiresAt debe ser posterior a createdAt");
        }
        this.updatedAt = this.createdAt;
        this.lastSentAt = this.createdAt;
        this.resendCount = 0;
        this.status = InvitationStatus.PENDING;
    }

    /**
     * Reenvío: PENDING vigente → PENDING con un token nuevo y una vigencia nueva. El hash anterior desaparece, de modo
     * que cualquier enlace previo (incluido uno que un evento de entrega antiguo envíe más tarde) deja de ser válido.
     * Una invitación vencida no se reactiva: se crea una invitación nueva.
     */
    public void rotateToken(String newTokenHash, Instant now, Instant newExpiresAt) {
        requirePendingAndCurrent(now);
        if (!InvitationTokenGenerator.isValidHash(newTokenHash)) {
            throw new IllegalArgumentException("tokenHash debe ser un SHA-256 hexadecimal en minúsculas");
        }
        if (newTokenHash.equals(tokenHash)) {
            throw new IllegalArgumentException("El token nuevo debe ser distinto del anterior");
        }
        Instant at = micros(now);
        Instant expiration = micros(Objects.requireNonNull(newExpiresAt, "newExpiresAt"));
        if (!expiration.isAfter(at)) {
            throw new IllegalArgumentException("La nueva expiración debe ser posterior al reenvío");
        }
        this.tokenHash = newTokenHash;
        this.expiresAt = expiration;
        this.resendCount++;
        this.lastSentAt = at;
        this.updatedAt = at;
    }

    /**
     * Estado efectivo para consultas: una PENDING vencida se informa como EXPIRED aunque el estado persistido aún no
     * se haya actualizado. La aceptación nunca depende de este valor sino de {@link #isAcceptable(Instant)}.
     */
    public InvitationStatus effectiveStatus(Instant now) {
        return status == InvitationStatus.PENDING && isExpired(now) ? InvitationStatus.EXPIRED : status;
    }

    /** Último registro de entrega; para filas anteriores al reenvío, la creación. */
    public Instant getLastSentAt() {
        return lastSentAt != null ? lastSentAt : createdAt;
    }

    public int getResendCount() { return resendCount; }

    /** {@code true} si {@code now} alcanzó o superó {@code expiresAt}, cualquiera que sea el estado. */
    public boolean isExpired(Instant now) {
        return !Objects.requireNonNull(now, "now").isBefore(expiresAt);
    }

    public boolean isPending() {
        return status == InvitationStatus.PENDING;
    }

    /** PENDING y no vencida. Condición necesaria, no suficiente, para aceptar. */
    public boolean isAcceptable(Instant now) {
        return isPending() && !isExpired(now);
    }

    /**
     * PENDING → ACCEPTED. El servicio de aplicación debe haber validado antes el token y que el correo
     * verificado del usuario coincide con el de la invitación.
     */
    public void markAccepted(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = micros(now);
        this.status = InvitationStatus.ACCEPTED;
        this.acceptedBy = userId;
        this.acceptedAt = at;
        this.updatedAt = at;
    }

    /** PENDING (vigente) → REVOKED. Los permisos del actor se validan en el caso de uso. */
    public void markRevoked(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = micros(now);
        this.status = InvitationStatus.REVOKED;
        this.revokedBy = userId;
        this.revokedAt = at;
        this.updatedAt = at;
    }

    /**
     * PENDING (vigente) → DECLINED. El servicio de aplicación debe haber validado que el correo verificado vigente del
     * actor coincide con el de la invitación.
     */
    public void markDeclined(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        requirePendingAndCurrent(now);
        Instant at = micros(now);
        this.status = InvitationStatus.DECLINED;
        this.declinedBy = userId;
        this.declinedAt = at;
        this.updatedAt = at;
    }

    /** PENDING vencida → EXPIRED. */
    public void markExpired(Instant now) {
        requireNotTerminal();
        if (!isExpired(now)) {
            throw new InvitationStateException(Reason.NOT_EXPIRED);
        }
        this.status = InvitationStatus.EXPIRED;
        this.updatedAt = micros(now);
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
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol es obligatorio");
        }
        if (role == CompanyRole.OWNER) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "El rol OWNER no puede asignarse mediante invitaciones");
        }
        return role;
    }

    private static Instant micros(Instant instant) {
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

    /** Sin hash ni correo, para que un log accidental no exponga datos. */
    @Override
    public String toString() {
        return "CompanyInvitation[id=" + id + ", status=" + status + ", role=" + role + "]";
    }
}
