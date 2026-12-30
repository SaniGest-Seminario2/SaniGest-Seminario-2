-- Schema of notification-service when Flyway was introduced: what Hibernate and the old startup scripts had created.
-- Databases that already existed are marked as version 1 without running it (spring.flyway.baseline-on-migrate).
-- A merged migration is never edited: a mistake is fixed with another one.
-- There are no foreign keys to other services: company_id and reference_id are logical references.

-- ===== notifications =====
CREATE TABLE notifications (
    id                  UUID PRIMARY KEY,
    attempts            INTEGER        NOT NULL,
    channel             VARCHAR(20)    NOT NULL,
    claim_id            UUID,
    company_id          BIGINT,
    correlation_id      VARCHAR(100),
    created_at          TIMESTAMPTZ(6) NOT NULL,
    delivery_started_at TIMESTAMPTZ(6),
    expires_at          TIMESTAMPTZ(6),
    last_error_code     VARCHAR(100),
    locked_by           VARCHAR(100),
    locked_until        TIMESTAMPTZ(6),
    next_attempt_at     TIMESTAMPTZ(6) NOT NULL,
    recipient           VARCHAR(254)   NOT NULL,
    reference_id        VARCHAR(100),
    sent_at             TIMESTAMPTZ(6),
    smtp_message_id     VARCHAR(255),
    source_event_id     UUID           NOT NULL,
    source_service      VARCHAR(100)   NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    template_key        VARCHAR(100)   NOT NULL,
    template_version    INTEGER        NOT NULL,
    type                VARCHAR(50)    NOT NULL,
    updated_at          TIMESTAMPTZ(6) NOT NULL,
    version             BIGINT         NOT NULL,
    CONSTRAINT notifications_channel_check CHECK (channel = 'EMAIL'),
    CONSTRAINT notifications_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'CANCELLED', 'EXPIRED', 'DELIVERY_UNKNOWN')),
    -- A new value of NotificationType needs a migration that extends this rule.
    CONSTRAINT notifications_type_check
        CHECK (type IN ('COMPANY_INVITATION', 'INVOICE_ISSUED', 'SUBSCRIPTION_NOTICE', 'COLLECTION_REMINDER')),
    CONSTRAINT ck_notifications_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_notifications_template_version CHECK (template_version > 0),
    CONSTRAINT ck_notifications_text_fields
        CHECK (btrim(source_service) <> '' AND btrim(recipient) <> '' AND btrim(template_key) <> ''
            AND (reference_id IS NULL OR btrim(reference_id) <> '')
            AND (correlation_id IS NULL OR btrim(correlation_id) <> '')),
    CONSTRAINT ck_notifications_company_id CHECK (company_id IS NULL OR company_id > 0),
    -- expires_at > created_at except in a notification recorded already expired (Inbox: the event arrived after
    -- expiring), which is born EXPIRED and never becomes available for sending.
    CONSTRAINT ck_notifications_dates
        CHECK (updated_at >= created_at
            AND (expires_at IS NULL OR expires_at > created_at OR status = 'EXPIRED')
            AND (sent_at IS NULL OR sent_at >= created_at)),
    -- SENT <=> sent_at set.
    CONSTRAINT ck_notifications_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    -- PROCESSING <=> complete lease (locked_by, locked_until and claim_id); outside PROCESSING there is no lease.
    CONSTRAINT ck_notifications_claim
        CHECK ((status = 'PROCESSING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL AND claim_id IS NOT NULL)
            OR (status <> 'PROCESSING' AND locked_by IS NULL AND locked_until IS NULL AND claim_id IS NULL)),
    -- A notification claimed, sent or with an unknown delivery has used up at least one attempt.
    CONSTRAINT ck_notifications_claimed_attempts
        CHECK (status NOT IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN') OR attempts > 0),
    -- delivery_started_at: confirmed start of the SMTP operation. It can only stay set while it is being processed or
    -- when the result needs it for traceability (SENT, DELIVERY_UNKNOWN, FAILED after an SMTP rejection). PENDING
    -- (retry because of a certain non-acceptance), EXPIRED and CANCELLED never keep it. DELIVERY_UNKNOWN always has
    -- it: there is only ambiguity if the sending could have started.
    CONSTRAINT ck_notifications_delivery_started
        CHECK ((delivery_started_at IS NULL OR status IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN', 'FAILED'))
            AND (status <> 'DELIVERY_UNKNOWN' OR delivery_started_at IS NOT NULL)
            AND (delivery_started_at IS NULL OR delivery_started_at >= created_at)),
    -- smtp_message_id only after an SMTP acceptance (SENT) or as late evidence of an unknown delivery.
    CONSTRAINT ck_notifications_smtp_message_id
        CHECK (smtp_message_id IS NULL OR (status IN ('SENT', 'DELIVERY_UNKNOWN') AND btrim(smtp_message_id) <> ''))
);

-- Identity of the delivery: the same event cannot generate two equivalent deliveries (same type, channel
-- and normalized recipient). Its first column also serves the searches by source_event_id.
CREATE UNIQUE INDEX uk_notifications_source_delivery ON notifications (source_event_id, type, channel, recipient);

-- Delivery Worker: eligible PENDING notifications, in claiming order (next_attempt_at, created_at, id).
CREATE INDEX idx_notifications_pending ON notifications (next_attempt_at, created_at, id) WHERE status = 'PENDING';

-- Delivery Worker: recovery of expired leases.
CREATE INDEX idx_notifications_processing_lease ON notifications (locked_until) WHERE status = 'PROCESSING';

-- Search of an invitation's notifications (closure and supersession).
CREATE INDEX idx_notifications_reference ON notifications (reference_id, type) WHERE reference_id IS NOT NULL;

-- ===== notification_payloads =====
-- One to one with notifications. Local FK: deleting the notification deletes its payload and its encrypted material.
CREATE TABLE notification_payloads (
    notification_id UUID PRIMARY KEY,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    payload_version INTEGER        NOT NULL,
    protected_data  JSONB,
    template_data   JSONB          NOT NULL,
    updated_at      TIMESTAMPTZ(6) NOT NULL,
    version         BIGINT         NOT NULL,
    CONSTRAINT fk_notification_payloads_notification
        FOREIGN KEY (notification_id) REFERENCES notifications (id) ON DELETE CASCADE,
    CONSTRAINT ck_notification_payloads_version CHECK (payload_version > 0),
    CONSTRAINT ck_notification_payloads_json
        CHECK (jsonb_typeof(template_data) = 'object'
            AND (protected_data IS NULL OR jsonb_typeof(protected_data) = 'object')),
    CONSTRAINT ck_notification_payloads_dates CHECK (updated_at >= created_at)
);

-- Cleanup of secrets (NotificationPayloadCleanupService): it only goes through payloads that still store encrypted
-- material.
CREATE INDEX idx_notification_payloads_protected ON notification_payloads (notification_id)
    WHERE protected_data IS NOT NULL;

-- ===== inbox_events =====
CREATE TABLE inbox_events (
    id                  UUID PRIMARY KEY,
    aggregate_id        VARCHAR(100)   NOT NULL,
    aggregate_type      VARCHAR(100)   NOT NULL,
    consumer_name       VARCHAR(100)   NOT NULL,
    created_at          TIMESTAMPTZ(6) NOT NULL,
    event_id            UUID           NOT NULL,
    event_type          VARCHAR(150)   NOT NULL,
    event_version       INTEGER        NOT NULL,
    kafka_offset        BIGINT         NOT NULL,
    last_error_code     VARCHAR(100),
    occurred_at         TIMESTAMPTZ(6) NOT NULL,
    partition_number    INTEGER        NOT NULL,
    payload_fingerprint VARCHAR(64)    NOT NULL,
    processed_at        TIMESTAMPTZ(6),
    received_at         TIMESTAMPTZ(6) NOT NULL,
    source_service      VARCHAR(100)   NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    topic               VARCHAR(249)   NOT NULL,
    updated_at          TIMESTAMPTZ(6) NOT NULL,
    version             BIGINT         NOT NULL,
    CONSTRAINT inbox_events_status_check CHECK (status IN ('RECEIVED', 'PROCESSED', 'REJECTED')),
    CONSTRAINT ck_inbox_events_event_version CHECK (event_version > 0),
    CONSTRAINT ck_inbox_events_transport
        CHECK (partition_number >= 0 AND kafka_offset >= 0 AND btrim(topic) <> ''),
    CONSTRAINT ck_inbox_events_text_fields
        CHECK (btrim(consumer_name) <> '' AND btrim(event_type) <> '' AND btrim(source_service) <> ''
            AND btrim(aggregate_type) <> '' AND btrim(aggregate_id) <> ''),
    CONSTRAINT ck_inbox_events_fingerprint CHECK (payload_fingerprint ~ '^[0-9a-f]{64}$'),
    -- PROCESSED <=> processed_at; REJECTED <=> error code.
    CONSTRAINT ck_inbox_events_status
        CHECK ((status = 'PROCESSED') = (processed_at IS NOT NULL)
            AND (status = 'REJECTED') = (last_error_code IS NOT NULL)),
    CONSTRAINT ck_inbox_events_dates
        CHECK (updated_at >= created_at AND (processed_at IS NULL OR processed_at >= created_at))
);

-- Identity of the event for a logical consumer. ON CONFLICT (consumer_name, event_id) uses this index.
CREATE UNIQUE INDEX uk_inbox_events_consumer_event ON inbox_events (consumer_name, event_id);

-- ===== rejected_kafka_messages: quarantine =====
CREATE TABLE rejected_kafka_messages (
    id                  UUID PRIMARY KEY,
    consumer_name       VARCHAR(100)   NOT NULL,
    error_code          VARCHAR(100)   NOT NULL,
    event_id            UUID,
    kafka_offset        BIGINT         NOT NULL,
    partition_number    INTEGER        NOT NULL,
    payload_bytes       INTEGER        NOT NULL,
    payload_fingerprint VARCHAR(64),
    raw_payload_sha256  VARCHAR(64),
    received_at         TIMESTAMPTZ(6) NOT NULL,
    record_timestamp    TIMESTAMPTZ(6) NOT NULL,
    rejected_at         TIMESTAMPTZ(6) NOT NULL,
    topic               VARCHAR(249)   NOT NULL,
    CONSTRAINT ck_rejected_kafka_messages_transport
        CHECK (partition_number >= 0 AND kafka_offset >= 0 AND payload_bytes >= 0 AND btrim(topic) <> ''
            AND btrim(consumer_name) <> ''),
    CONSTRAINT ck_rejected_kafka_messages_error_code CHECK (btrim(error_code) <> ''),
    CONSTRAINT ck_rejected_kafka_messages_hashes
        CHECK ((payload_fingerprint IS NULL OR payload_fingerprint ~ '^[0-9a-f]{64}$')
            AND (raw_payload_sha256 IS NULL OR raw_payload_sha256 ~ '^[0-9a-f]{64}$'))
);

-- A Kafka record (consumer + location) is quarantined only once.
CREATE UNIQUE INDEX uk_rejected_kafka_messages_record
    ON rejected_kafka_messages (consumer_name, topic, partition_number, kafka_offset);

-- Diagnosis per event (eventId conflicts). Partial: many rejections have no eventId.
CREATE INDEX idx_rejected_kafka_messages_event ON rejected_kafka_messages (event_id) WHERE event_id IS NOT NULL;

-- ===== invitation_closures =====
-- Closures of invitations (company.invitation.closed v1): final mark per invitation. A delivery event that arrives
-- after the closure (concurrent outbox, retry, reprocessing) is born CANCELLED instead of being sent.
-- Identifiers only: no email, token or company name.
CREATE TABLE invitation_closures (
    invitation_id   UUID PRIMARY KEY,
    company_id      BIGINT      NOT NULL,
    reason          VARCHAR(20) NOT NULL,
    closed_at       TIMESTAMPTZ NOT NULL,
    source_event_id UUID        NOT NULL,
    recorded_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_invitation_closures_reason CHECK (reason IN ('REVOKED', 'ACCEPTED', 'DECLINED')),
    CONSTRAINT ck_invitation_closures_company_id CHECK (company_id > 0)
);
