package com.sanigest.user.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.sanigest.user.enums.UserStatus;

@Entity
@Table(
    name = "users",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_users_identity",
            columnNames = {
                "identity_issuer",
                "identity_subject"
            }
        )
    },
    indexes = {
        @Index(
            name = "idx_users_email",
            columnList = "email"
        )
    }
)
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(
        name = "identity_issuer",
        nullable = false,
        updatable = false,
        length = 512
    )
    private String identityIssuer;

    @Column(
        name = "identity_subject",
        nullable = false,
        updatable = false,
        length = 255
    )
    private String identitySubject;
    @Column(name = "first_name", nullable = false, length = 150)
    private String firstName;
    @Column(name = "last_name", nullable = false, length = 150)
    private String lastName;
    @Column(nullable = false, unique = true, length = 254)
    private String email;
    @Column(length = 30)
    private String phone;
    @Column(name = "avatar_url", length = 500)
    private String avatarUrl;
    @Column(name = "email_verified", nullable = false)
    private Boolean emailVerified;
    /** Idioma de la interfaz ({@code es-DO} o {@code en-US}). Nulo si aún no eligió. Es de SaniGest, no de Keycloak. */
    @Column(length = 10)
    private String locale;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private UserStatus status;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * {@code iat} del último access token cuyos datos de identidad se aplicaron (o con el que se creó el perfil). Un
     * token emitido en ese instante o antes no puede modificar el perfil: así un JWT antiguo nunca revierte un cambio
     * ya sincronizado. Nulo en perfiles creados antes de la sincronización.
     */
    @Column(name = "identity_synced_at")
    private Instant identitySyncedAt;

    protected User() {}

    public User(
        String identityIssuer,
        String identitySubject,
        String firstName,
        String lastName,
        String email,
        boolean emailVerified
    ) {
        this.identityIssuer = identityIssuer;
        this.identitySubject = identitySubject;
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email;
        this.emailVerified = emailVerified;
        this.status = emailVerified
            ? UserStatus.ACTIVE
            : UserStatus.PENDING_VERIFICATION;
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

    /**
     * {@code true} si un token emitido en {@code issuedAt} es anterior o igual al último aplicado y, por tanto, no
     * puede modificar el perfil. Sin {@code issuedAt} no hay forma de ordenar el cambio: se trata como obsoleto.
     */
    public boolean isStaleIdentity(Instant issuedAt) {
        return issuedAt == null || (identitySyncedAt != null && !issuedAt.isAfter(identitySyncedAt));
    }

    /**
     * Aplica los campos cuya fuente de verdad es Keycloak (nombre, apellido, correo y verificación) y devuelve los
     * nombres de los campos que cambiaron. Los valores ausentes o en blanco no sobrescriben los existentes. No toca
     * los campos propios de SaniGest (UUID, identidad externa, estado, teléfono, avatar, creación). Solo si hubo
     * cambios avanza {@code identitySyncedAt}, de modo que {@code updatedAt} cambia únicamente con una modificación real.
     */
    public Set<String> synchronizeIdentity(String newFirstName, String newLastName, String newEmail,
            boolean newEmailVerified, Instant issuedAt) {
        Objects.requireNonNull(issuedAt, "issuedAt");
        if (isStaleIdentity(issuedAt)) {
            throw new IllegalStateException("Actualización de identidad obsoleta");
        }
        var changed = new LinkedHashSet<String>();
        if (hasText(newFirstName) && !newFirstName.strip().equals(firstName)) {
            firstName = newFirstName.strip();
            changed.add("firstName");
        }
        if (hasText(newLastName) && !newLastName.strip().equals(lastName)) {
            lastName = newLastName.strip();
            changed.add("lastName");
        }
        if (hasText(newEmail) && !canonicalEmail(newEmail).equals(canonicalEmail(email))) {
            email = canonicalEmail(newEmail);
            changed.add("email");
        }
        if (emailVerified == null || emailVerified != newEmailVerified) {
            emailVerified = newEmailVerified;
            changed.add("emailVerified");
        }
        if (!changed.isEmpty()) {
            identitySyncedAt = issuedAt;
        }
        return java.util.Collections.unmodifiableSet(changed);
    }

    /** Cambia el teléfono, que es de SaniGest y no de Keycloak. En blanco o nulo lo quita. */
    public void changePhone(String newPhone) {
        phone = hasText(newPhone) ? newPhone.strip() : null;
    }

    public void changeLocale(String newLocale) {
        locale = newLocale;
    }

    /** Correo normalizado como lo compara el resto de SaniGest (strip + minúsculas, {@code Locale.ROOT}). */
    public static String canonicalEmail(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public UUID getId() { return id; }
    public String getIdentityIssuer() { return identityIssuer; }
    public String getIdentitySubject() { return identitySubject; }
    public Instant getIdentitySyncedAt() { return identitySyncedAt; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getAvatarUrl() { return avatarUrl; }
    public String getLocale() { return locale; }
    public Boolean getEmailVerified() { return emailVerified; }
    public UserStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
