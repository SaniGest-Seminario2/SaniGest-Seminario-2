package com.sanigest.notification.enums.status;

/**
 * Status of an event in the Inbox. It is persisted as text.
 * <ul>
 *   <li>{@link #RECEIVED}: recorded within the processing transaction. It moves to PROCESSED in the same
 *       transaction, so it is not visible after a commit; if the transaction is rolled back, no row
 *       remains.</li>
 *   <li>{@link #PROCESSED}: business effects persisted (the notification exists). It does not imply
 *   sending.</li>
 *   <li>{@link #REJECTED}: identifiable event definitively rejected (invalid contract). It is never used
 *       for transient errors.</li>
 * </ul>
 */
public enum InboxStatus {
    RECEIVED,
    PROCESSED,
    REJECTED
}
