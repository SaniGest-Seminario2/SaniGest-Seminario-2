package com.sanigest.notification.dtos;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Variables tipadas de la plantilla {@code company-invitation} v1. Solo se mapean los campos permitidos: nunca
 * {@code tokenHash}, claves, ciphertext, nonce, AAD, JWT, {@code invitedBy} ni entidades.
 * <p>
 * Contiene el enlace de invitación (con el token): no es un {@code record} para que {@link #toString()} no lo imprima
 * automáticamente; la representación textual está redactada. Vida corta: se construye justo antes de renderizar.
 * <p>
 * {@code role} y {@code expiresAt} se conservan para trazabilidad del modelo, pero la plantilla recibe solo los textos
 * de presentación ({@code roleDisplayName}, {@code formattedExpiration}): las plantillas no formatean ni traducen.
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

    /** Exactamente {@link NotificationTemplateCatalog#COMPANY_INVITATION_VARIABLES}, todos texto. */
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
