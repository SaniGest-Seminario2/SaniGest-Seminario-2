-- outbox_events: restricciones e indices parciales que Hibernate (ddl-auto) no puede expresar.
-- Mismo mecanismo que company-invitations.sql: se ejecuta tras la DDL de Hibernate en cada arranque
-- y es idempotente. Ninguna condicion de indice parcial usa la hora actual.

-- Eventos listos para publicar, en orden de llegada.
CREATE INDEX IF NOT EXISTS idx_outbox_pending_events
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

-- Recuperacion de leases vencidos de eventos PROCESSING.
CREATE INDEX IF NOT EXISTS idx_outbox_processing_lease
    ON outbox_events (locked_until)
    WHERE status = 'PROCESSING';

-- Un unico evento de creacion por invitacion. No limita otros eventos del mismo agregado.
CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_invitation_created
    ON outbox_events (aggregate_id)
    WHERE aggregate_type = 'COMPANY_INVITATION' AND event_type = 'company.invitation.created';

ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_attempts,
    ADD CONSTRAINT ck_outbox_events_attempts CHECK (attempts >= 0);

ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_event_version,
    ADD CONSTRAINT ck_outbox_events_event_version CHECK (event_version > 0);

ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_payload_object,
    ADD CONSTRAINT ck_outbox_events_payload_object CHECK (jsonb_typeof(payload) = 'object');

ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_published,
    ADD CONSTRAINT ck_outbox_events_published
        CHECK ((status = 'PUBLISHED' AND published_at IS NOT NULL)
            OR (status <> 'PUBLISHED' AND published_at IS NULL));

ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_lease,
    ADD CONSTRAINT ck_outbox_events_lease
        CHECK ((status = 'PROCESSING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL)
            OR (status <> 'PROCESSING' AND locked_by IS NULL AND locked_until IS NULL));
