package com.sanigest.user.entity;

import com.sanigest.user.dtos.UserStatus;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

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
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private UserStatus status;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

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
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public UUID getId() { return id; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getAvatarUrl() { return avatarUrl; }
    public Boolean getEmailVerified() { return emailVerified; }
    public UserStatus getStatus() { return status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
