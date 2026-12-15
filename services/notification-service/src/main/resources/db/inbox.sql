-- Inbox Pattern, payloads de notificacion y cuarentena de Kafka. Mismo mecanismo que notifications.sql: se ejecuta
-- tras la DDL de Hibernate en cada arranque y es idempotente. Sin claves foraneas hacia otros servicios.

-- ===== inbox_events =====
-- Identidad del evento para un consumidor logico. ON CONFLICT (consumer_name, event_id) usa este indice.
CREATE UNIQUE INDEX IF NOT EXISTS uk_inbox_events_consumer_event
    ON inbox_events (consumer_name, event_id);

ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_event_version,
    ADD CONSTRAINT ck_inbox_events_event_version CHECK (event_version > 0);

ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_transport,
    ADD CONSTRAINT ck_inbox_events_transport
        CHECK (partition_number >= 0 AND kafka_offset >= 0 AND btrim(topic) <> '');

ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_text_fields,
    ADD CONSTRAINT ck_inbox_events_text_fields
        CHECK (btrim(consumer_name) <> '' AND btrim(event_type) <> '' AND btrim(source_service) <> ''
            AND btrim(aggregate_type) <> '' AND btrim(aggregate_id) <> '');

ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_fingerprint,
    ADD CONSTRAINT ck_inbox_events_fingerprint CHECK (payload_fingerprint ~ '^[0-9a-f]{64}$');

-- PROCESSED <=> processed_at; REJECTED <=> codigo de error.
ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_status,
    ADD CONSTRAINT ck_inbox_events_status
        CHECK ((status = 'PROCESSED') = (processed_at IS NOT NULL)
            AND (status = 'REJECTED') = (last_error_code IS NOT NULL));

ALTER TABLE inbox_events
    DROP CONSTRAINT IF EXISTS ck_inbox_events_dates,
    ADD CONSTRAINT ck_inbox_events_dates
        CHECK (updated_at >= created_at AND (processed_at IS NULL OR processed_at >= created_at));

-- ===== notification_payloads =====
-- Uno a uno con notifications (la PK notification_id ya es unica). FK local: borrar la notificacion borra su
-- payload y su material cifrado.
ALTER TABLE notification_payloads
    DROP CONSTRAINT IF EXISTS fk_notification_payloads_notification,
    ADD CONSTRAINT fk_notification_payloads_notification
        FOREIGN KEY (notification_id) REFERENCES notifications (id) ON DELETE CASCADE;

ALTER TABLE notification_payloads
    DROP CONSTRAINT IF EXISTS ck_notification_payloads_version,
    ADD CONSTRAINT ck_notification_payloads_version CHECK (payload_version > 0);

ALTER TABLE notification_payloads
    DROP CONSTRAINT IF EXISTS ck_notification_payloads_json,
    ADD CONSTRAINT ck_notification_payloads_json
        CHECK (jsonb_typeof(template_data) = 'object'
            AND (protected_data IS NULL OR jsonb_typeof(protected_data) = 'object'));

ALTER TABLE notification_payloads
    DROP CONSTRAINT IF EXISTS ck_notification_payloads_dates,
    ADD CONSTRAINT ck_notification_payloads_dates CHECK (updated_at >= created_at);

-- Limpieza de secretos (NotificationPayloadCleanupService): solo recorre payloads que aun guardan material cifrado.
CREATE INDEX IF NOT EXISTS idx_notification_payloads_protected
    ON notification_payloads (notification_id)
    WHERE protected_data IS NOT NULL;

-- ===== rejected_kafka_messages =====
-- Un registro Kafka (consumidor + ubicacion) se pone en cuarentena una sola vez.
CREATE UNIQUE INDEX IF NOT EXISTS uk_rejected_kafka_messages_record
    ON rejected_kafka_messages (consumer_name, topic, partition_number, kafka_offset);

-- Diagnostico por evento (conflictos de eventId). Parcial: muchos rechazos no tienen eventId.
CREATE INDEX IF NOT EXISTS idx_rejected_kafka_messages_event
    ON rejected_kafka_messages (event_id)
    WHERE event_id IS NOT NULL;

ALTER TABLE rejected_kafka_messages
    DROP CONSTRAINT IF EXISTS ck_rejected_kafka_messages_transport,
    ADD CONSTRAINT ck_rejected_kafka_messages_transport
        CHECK (partition_number >= 0 AND kafka_offset >= 0 AND payload_bytes >= 0 AND btrim(topic) <> ''
            AND btrim(consumer_name) <> '');

ALTER TABLE rejected_kafka_messages
    DROP CONSTRAINT IF EXISTS ck_rejected_kafka_messages_error_code,
    ADD CONSTRAINT ck_rejected_kafka_messages_error_code CHECK (btrim(error_code) <> '');

ALTER TABLE rejected_kafka_messages
    DROP CONSTRAINT IF EXISTS ck_rejected_kafka_messages_hashes,
    ADD CONSTRAINT ck_rejected_kafka_messages_hashes
        CHECK ((payload_fingerprint IS NULL OR payload_fingerprint ~ '^[0-9a-f]{64}$')
            AND (raw_payload_sha256 IS NULL OR raw_payload_sha256 ~ '^[0-9a-f]{64}$'));
