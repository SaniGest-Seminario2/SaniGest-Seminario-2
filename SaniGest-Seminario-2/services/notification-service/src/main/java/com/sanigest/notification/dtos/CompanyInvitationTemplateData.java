package com.sanigest.notification.dtos;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Typed variables of the {@code company-invitation} v1 template. Only the allowed fields are mapped: never
 * {@code tokenHash}, keys, ciphertext, nonce, AAD, JWT, {@code invitedBy} or entities.
 * <p>
 * It contains the invitation link (with the token): it is not a {@code record} so that {@link #toString()} does not
 * print it automatically; the text representation is redacted. Short life: it is built right before rendering.
 * <p>
 * {@code role} and {@code expiresAt} are kept for the model's traceability, but the template only receives the
 * presentation texts ({@code roleDisplayName}, {@code formattedExpiration}): templates neither format nor translate.
 */
public final class CompanyInvitationTemplateData {

    private final String applicationName;
    private final String companyName;
    private final String recipientEmail;
    private final String role;
    private final String roleDisplayName;
    private final String invitationLink;
    private final Instant expiresAt;
    private final String formattedExpiration;

    public CompanyInvitationTemplateData(String applicationName, String companyName, String recipientEmail, String role,
                                         String roleDisplayName, String invitationLink, Instant expiresAt,
                                         String formattedExpiration) {
        this.applicationName = Objects.requireNonNull(applicationName, "applicationName");
        this.companyName = Objects.requireNonNull(companyName, "companyName");
        this.recipientEmail = Objects.requireNonNull(recipientEmail, "recipientEmail");
        this.role = Objects.requireNonNull(role, "role");
        this.roleDisplayName = Objects.requireNonNull(roleDisplayName, "roleDisplayName");
        this.invitationLink = Objects.requireNonNull(invitationLink, "invitationLink");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.formattedExpiration = Objects.requireNonNull(formattedExpiration, "formattedExpiration");
    }

    /** Exactly {@link NotificationTemplateCatalog#COMPANY_INVITATION_VARIABLES}, all text. */
    public Map<String, Object> toVariables() {
        return Map.of(
            "applicationName", applicationName,
            "companyName", companyName,
            "recipientEmail", recipientEmail,
            "roleDisplayName", roleDisplayName,
            "invitationLink", invitationLink,
            "formattedExpiration", formattedExpiration);
    }

    public String role() { return role; }
    public Instant expiresAt() { return expiresAt; }

    @Override
    public String toString() {
        return "CompanyInvitationTemplateData[role=" + role + ", expiresAt=" + expiresAt + ", content=REDACTED]";
    }
}
