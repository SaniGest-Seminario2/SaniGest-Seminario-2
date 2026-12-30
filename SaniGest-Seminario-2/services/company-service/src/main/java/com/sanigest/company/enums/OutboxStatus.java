package com.sanigest.company.enums;

/** Publication status of an outbox event. It is persisted as text. */
public enum OutboxStatus {
    /** Ready to be published when {@code nextAttemptAt} comes. Initial status. */
    PENDING,
    /** Temporarily claimed by a publisher (lease until {@code lockedUntil}). */
    PROCESSING,
    /** Kafka confirmed the publication. It does not mean the email was sent. */
    PUBLISHED,
    /** It ran out of retries; it requires review or explicit recovery. */
    FAILED
}
