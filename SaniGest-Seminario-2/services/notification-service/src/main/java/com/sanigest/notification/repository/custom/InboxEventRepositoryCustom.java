package com.sanigest.notification.repository.custom;

import java.time.Instant;
import java.util.UUID;
import com.sanigest.notification.entity.InboxEvent;

/** Atomic operations of the Inbox with explicit SQL. They require an active transaction. */
public interface InboxEventRepositoryCustom {

    /**
     * {@code INSERT … ON CONFLICT (consumer_name, event_id) DO NOTHING}. It does not abort the transaction on
     * a duplicate (there is no uniqueness exception to catch). If another concurrent transaction inserted the
     * same event and has not committed yet, PostgreSQL waits for it to finish.
     *
     * @return {@code true} if it was inserted; {@code false} if it already existed
     */
    boolean insertIfAbsent(InboxEvent event);

    /** RECEIVED → PROCESSED. @return {@code true} if the row was RECEIVED */
    boolean markProcessed(UUID id, Instant now);
}
