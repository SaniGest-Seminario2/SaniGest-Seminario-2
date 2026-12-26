package com.sanigest.notification.enums;

/**
 * Tipo de notificación: qué se comunica al destinatario. Es independiente del tipo de evento que la origina
 * ({@code company.invitation.created}), del topic Kafka, del canal y de la plantilla.
 * <p>
 * Cada tipo declara qué referencias de origen son obligatorias, para que la entidad las valide al crearse.
 */
public enum NotificationType {

    /** Invitación a una empresa: companyId, referenceId (id de la invitación) y expiración obligatorios. */
    COMPANY_INVITATION(true, true, true),

    /** Factura emitida enviada al cliente: companyId y referenceId (id de la factura) obligatorios; no vence. */
    INVOICE_ISSUED(true, true, false),

    /** Aviso sobre la suscripción de la empresa: companyId y referenceId (también la empresa) obligatorios; no vence. */
    SUBSCRIPTION_NOTICE(true, true, false),

    /** Recordatorio de cobro a un cliente: companyId y referenceId (id de la cuenta) obligatorios; no vence. */
    COLLECTION_REMINDER(true, true, false);

    private final boolean requiresCompany;
    private final boolean requiresReference;
    private final boolean requiresExpiration;

    NotificationType(boolean requiresCompany, boolean requiresReference, boolean requiresExpiration) {
        this.requiresCompany = requiresCompany;
        this.requiresReference = requiresReference;
        this.requiresExpiration = requiresExpiration;
    }

    public boolean requiresCompany() { return requiresCompany; }
    public boolean requiresReference() { return requiresReference; }
    public boolean requiresExpiration() { return requiresExpiration; }
}
