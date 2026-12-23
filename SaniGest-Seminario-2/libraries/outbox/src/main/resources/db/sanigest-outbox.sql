-- Tabla del Transactional Outbox (libraries/outbox). Idempotente: se ejecuta en cada arranque desde
-- spring.sql.init.schema-locations del servicio. Spring separa por ';', asi que no hay bloques DO.
CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(100) NOT NULL,
    aggregate_id    VARCHAR(100) NOT NULL,
    event_type      VARCHAR(150) NOT NULL,
    event_version   INT NOT NULL,
    topic           VARCHAR(249) NOT NULL,
    partition_key   VARCHAR(200) NOT NULL,
    payload         JSONB NOT NULL,
    status          VARCHAR(20) NOT NULL,
    attempts        INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    locked_by       VARCHAR(100),
    locked_until    TIMESTAMPTZ,
    claim_id        UUID,
    last_error      VARCHAR(1000),
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    published_at    TIMESTAMPTZ
);

-- Eventos listos para publicar, en orden de llegada.
CREATE INDEX IF NOT EXISTS idx_outbox_pending_events
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

-- Recuperacion de leases vencidos.
CREATE INDEX IF NOT EXISTS idx_outbox_processing_lease
    ON outbox_events (locked_until)
    WHERE status = 'PROCESSING';

ALTER TABLE outbox_events DROP CONSTRAINT IF EXISTS ck_outbox_events_status;
ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_events_status
    CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED'));

ALTER TABLE outbox_events DROP CONSTRAINT IF EXISTS ck_outbox_events_values;
ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_events_values
    CHECK (attempts >= 0 AND event_version > 0 AND jsonb_typeof(payload) = 'object');

-- Lease y claim_id existen exactamente mientras el evento esta reclamado.
ALTER TABLE outbox_events DROP CONSTRAINT IF EXISTS ck_outbox_events_claim;
ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_events_claim
    CHECK ((status = 'PROCESSING' AND claim_id IS NOT NULL AND locked_by IS NOT NULL AND locked_until IS NOT NULL)
        OR (status <> 'PROCESSING' AND claim_id IS NULL AND locked_by IS NULL AND locked_until IS NULL));

ALTER TABLE outbox_events DROP CONSTRAINT IF EXISTS ck_outbox_events_published;
ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_events_published
    CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL));
