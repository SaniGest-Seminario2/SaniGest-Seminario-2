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
    /** Interface language ({@code es-DO} or {@code en-US}). Null if they have not chosen yet. It belongs to SaniGest, not to Keycloak. */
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
     * {@code iat} of the last access token whose identity data was applied (or with which the profile was created). A
     * token issued at that instant or earlier cannot modify the profile: that way an old JWT never reverts an already
     * synchronized change. Null in profiles created before the synchronization.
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
     * {@code true} if a token issued at {@code issuedAt} is earlier than or equal to the last one applied and,
     * therefore, cannot modify the profile. Without {@code issuedAt} there is no way to order the change: it is
     * treated as stale.
     */
    public boolean isStaleIdentity(Instant issuedAt) {
        return issuedAt == null || (identitySyncedAt != null && !issuedAt.isAfter(identitySyncedAt));
    }

    /**
     * Applies the fields whose source of truth is Keycloak (first name, last name, email and verification) and returns
     * the names of the fields that changed. Missing or blank values do not overwrite the existing ones. It does not touch
     * SaniGest's own fields (UUID, external identity, status, phone number, avatar, creation). Only if there were changes
     * does it advance {@code identitySyncedAt}, so that {@code updatedAt} changes only with a real modification.
     */
    public Set<String> synchronizeIdentity(String newFirstName, String newLastName, String newEmail,
            boolean newEmailVerified, Instant issuedAt) {
        Objects.requireNonNull(issuedAt, "issuedAt");
        if (isStaleIdentity(issuedAt)) {
            throw new IllegalStateException("Stale identity update");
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

    /** Changes the phone number, which belongs to SaniGest and not to Keycloak. Blank or null removes it. */
    public void changePhone(String newPhone) {
        phone = hasText(newPhone) ? newPhone.strip() : null;
    }

    /** Blank or null: they use the company's language. */
    public void changeLocale(String newLocale) {
        locale = hasText(newLocale) ? newLocale : null;
    }

    /** Email normalized as the rest of SaniGest compares it (strip + lowercase, {@code Locale.ROOT}). */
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
