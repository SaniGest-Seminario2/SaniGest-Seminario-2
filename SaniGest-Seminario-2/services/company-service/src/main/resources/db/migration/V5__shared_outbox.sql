-- The service publishes with libraries/outbox, which does not use an optimistic lock version: each claim is protected by
-- its claim_id. The rest of the table is compatible and its rows, also the pending ones, stay as they are.
ALTER TABLE outbox_events DROP COLUMN version;
