package com.sanigest.company.enums.status;

/**
 * Life cycle of a company invitation. It is persisted as text (EnumType.STRING), never by ordinal.
 * <p>
 * Only PENDING is non-terminal. An ACCEPTED, EXPIRED, REVOKED or DECLINED invitation never goes back to
 * PENDING: to invite the recipient again a new invitation is created.
 * <p>
 * It does not represent the email's delivery (sent, delivered, failed): that belongs to the future
 * Notification Service.
 */
public enum InvitationStatus {
    /** Pending acceptance. */
    PENDING,
    /** Accepted successfully. Terminal. */
    ACCEPTED,
    /** It passed its expiry date and was recorded as such. Terminal. */
    EXPIRED,
    /** Canceled by an authorized actor. Terminal. */
    REVOKED,
    /**
     * Declined by its recipient. Terminal: it creates no membership and prevents accepting it later. To invite
     * again a new invitation is created (the unique index of PENDING only counts pending ones).
     */
    DECLINED;

    public boolean isTerminal() {
        return this != PENDING;
    }
}
