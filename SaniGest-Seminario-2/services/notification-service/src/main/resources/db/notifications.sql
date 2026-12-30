-- notifications: constraints and indexes Hibernate (ddl-auto: update) cannot express.
-- Same mechanism as Company Service: spring.sql.init runs it after Hibernate's DDL on each startup.
-- It is idempotent (IF NOT EXISTS / DROP IF EXISTS + ADD). No partial index condition uses the current time.
-- There are no foreign keys: company_id and reference_id are logical references to other services.

-- Identity of the delivery: the same event cannot generate two equivalent deliveries (same type, channel
-- and normalized recipient). Its first column also serves the searches by source_event_id.
CREATE UNIQUE INDEX IF NOT EXISTS uk_notifications_source_delivery
    ON notifications (source_event_id, type, channel, recipient);

-- Delivery Worker: eligible PENDING notifications, in claiming order (next_attempt_at, created_at, id).
CREATE INDEX IF NOT EXISTS idx_notifications_pending
    ON notifications (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

-- Delivery Worker: recovery of expired leases.
CREATE INDEX IF NOT EXISTS idx_notifications_processing_lease
    ON notifications (locked_until)
    WHERE status = 'PROCESSING';

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_attempts,
    ADD CONSTRAINT ck_notifications_attempts CHECK (attempts >= 0);

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_template_version,
    ADD CONSTRAINT ck_notifications_template_version CHECK (template_version > 0);

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_text_fields,
    ADD CONSTRAINT ck_notifications_text_fields
        CHECK (btrim(source_service) <> '' AND btrim(recipient) <> '' AND btrim(template_key) <> ''
            AND (reference_id IS NULL OR btrim(reference_id) <> '')
            AND (correlation_id IS NULL OR btrim(correlation_id) <> ''));

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_company_id,
    ADD CONSTRAINT ck_notifications_company_id CHECK (company_id IS NULL OR company_id > 0);

-- expires_at > created_at except in a notification recorded already expired (Inbox: the event arrived after
-- expiring), which is born EXPIRED and never becomes available for sending. It relaxes the previous version
-- of this rule, so the DROP + ADD of each startup is compatible with the existing rows.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_dates,
    ADD CONSTRAINT ck_notifications_dates
        CHECK (updated_at >= created_at
            AND (expires_at IS NULL OR expires_at > created_at OR status = 'EXPIRED')
            AND (sent_at IS NULL OR sent_at >= created_at));

-- SENT <=> sent_at set.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_sent,
    ADD CONSTRAINT ck_notifications_sent
        CHECK ((status = 'SENT') = (sent_at IS NOT NULL));

-- PROCESSING <=> complete lease (locked_by, locked_until and claim_id); outside PROCESSING there is no lease.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_claim,
    ADD CONSTRAINT ck_notifications_claim
        CHECK ((status = 'PROCESSING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL AND claim_id IS NOT NULL)
            OR (status <> 'PROCESSING' AND locked_by IS NULL AND locked_until IS NULL AND claim_id IS NULL));

-- A notification claimed, sent or with an unknown delivery has used up at least one attempt.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_claimed_attempts,
    ADD CONSTRAINT ck_notifications_claimed_attempts
        CHECK (status NOT IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN') OR attempts > 0);

-- ===== Delivery Worker =====
-- Values of the NotificationStatus enum. Hibernate (ddl-auto: update) creates notifications_status_check when creating
-- the table, but does not extend it when values are added: it is recreated here with DELIVERY_UNKNOWN. Compatible with
-- the existing rows.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_status_check,
    ADD CONSTRAINT notifications_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'CANCELLED', 'EXPIRED', 'DELIVERY_UNKNOWN'));

-- delivery_started_at: confirmed start of the SMTP operation. It can only stay set while it is being processed or
-- when the result needs it for traceability (SENT, DELIVERY_UNKNOWN, FAILED after an SMTP rejection). PENDING
-- (retry because of a certain non-acceptance), EXPIRED and CANCELLED never keep it. DELIVERY_UNKNOWN always has
-- it: there is only ambiguity if the sending could have started.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_delivery_started,
    ADD CONSTRAINT ck_notifications_delivery_started
        CHECK ((delivery_started_at IS NULL OR status IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN', 'FAILED'))
            AND (status <> 'DELIVERY_UNKNOWN' OR delivery_started_at IS NOT NULL)
            AND (delivery_started_at IS NULL OR delivery_started_at >= created_at));

-- smtp_message_id only after an SMTP acceptance (SENT) or as late evidence of an unknown delivery.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_smtp_message_id,
    ADD CONSTRAINT ck_notifications_smtp_message_id
        CHECK (smtp_message_id IS NULL OR (status IN ('SENT', 'DELIVERY_UNKNOWN') AND btrim(smtp_message_id) <> ''));

-- Notification types. Hibernate generates notifications_type_check when creating the table with the enum's values at
-- that moment and ddl-auto: update never updates it: a database created before INVOICE_ISSUED would reject those
-- rows.
-- When adding a value to NotificationType, add it here too.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_type_check,
    ADD CONSTRAINT notifications_type_check CHECK (type IN ('COMPANY_INVITATION', 'INVOICE_ISSUED', 'SUBSCRIPTION_NOTICE',
        'COLLECTION_REMINDER'));
