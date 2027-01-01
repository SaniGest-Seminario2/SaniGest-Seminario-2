package com.sanigest.notification.enums.type;

/**
 * Notification type: what is communicated to the recipient. It is independent of the type of the event that
 * causes it ({@code company.invitation.created}), of the Kafka topic, of the channel and of the template.
 * <p>
 * Each type declares which source references are required, so that the entity validates them when created.
 */
public enum NotificationType {

    /** Invitation to a company: companyId, referenceId (the invitation's id) and expiration required. */
    COMPANY_INVITATION(true, true, true),

    /** Issued invoice sent to the customer: companyId and referenceId (the invoice's id) required; it does not expire. */
    INVOICE_ISSUED(true, true, false),

    /** Notice about the company's subscription: companyId and referenceId (also the company) required; it does not expire. */
    SUBSCRIPTION_NOTICE(true, true, false),

    /** Payment reminder to a customer: companyId and referenceId (the receivable's id) required; it does not expire. */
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
