package com.sanigest.notification.enums.status;

/**
 * Result of processing an event, only after a committed transaction. A transient error is not a
 * result: it is propagated as an exception and the offset is not committed.
 */
public enum InboxProcessingResult {
    /** New event: Inbox PROCESSED and business effects persisted. */
    PROCESSED,
    /** Already processed with the same content: effects are not repeated. */
    DUPLICATE,
    /** Permanent rejection recorded (Inbox REJECTED and quarantine). */
    REJECTED,
    /** Same eventId with different content: nothing is touched and it is recorded in quarantine. */
    CONFLICT
}
