package com.sanigest.messaging.kafka.contract;

/**
 * Processes a record received with {@link MessagingService#subscribeRecords}.
 * <ul>
 *   <li>If it finishes without an exception, the library commits the offset {@code offset + 1} synchronously
 *   before
 *       processing that partition's next record. The handler must have made its effect durable
 *       (for example, committed its transaction) before returning control.</li>
 *   <li>If it throws an exception, the offset is not committed: the partition is paused with backoff and the
 *   same record
 *       is delivered again. The handler itself must resolve permanent errors (invalid messages)
 *       (durable quarantine) and return control normally; otherwise, the partition will not move forward.</li>
 * </ul>
 * It is always called from the consumer thread, never concurrently for the same subscription.
 */
@FunctionalInterface
public interface RecordHandler {
    void handle(IncomingRecord record) throws Exception;
}
