-- Stock movements received from Billing and Purchasing Service through Kafka (inventory.stock-movements.v1).
-- Idempotent: it runs on each startup.

-- Inbox: one movement applied per eventId. It deduplicates redeliveries (the producer's outbox is at-least-once)
-- in the same transaction that updates current_stock.
CREATE TABLE IF NOT EXISTS processed_stock_movements (
    event_id      UUID PRIMARY KEY,
    company_id    BIGINT NOT NULL,
    source_type   VARCHAR(30) NOT NULL,
    source_id     UUID NOT NULL,
    direction     VARCHAR(10) NOT NULL,
    applied_lines INT NOT NULL,
    skipped_lines INT NOT NULL,
    clamped_lines INT NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL
);

-- Invalid messages (permanent): they are stored for review and the offset advances. Without a payload: only coordinates.
CREATE TABLE IF NOT EXISTS rejected_stock_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);
