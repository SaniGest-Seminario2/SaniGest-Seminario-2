-- outbox_events: constraints and partial indexes Hibernate (ddl-auto) cannot express.
-- Same mechanism as company-invitations.sql: it runs after Hibernate's DDL on each startup and is
-- idempotent. No partial index condition uses the current time.

-- Events ready to publish, in order of arrival.
CREATE INDEX IF NOT EXISTS idx_outbox_pending_events
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

-- Recovery of expired leases of PROCESSING events.
CREATE INDEX IF NOT EXISTS idx_outbox_processing_lease
    ON outbox_events (locked_until)
    WHERE status = 'PROCESSING';

-- A single delivery event per invitation and validity window (data.expiresAt). The creation and each resend (which
-- rotates the token and renews the validity) use the same company.invitation.created v1 contract with their own
-- eventId; a second event for the same validity (double insertion of the same creation or of the same resend) is
-- rejected.
-- NULLS NOT DISTINCT: a payload without expiresAt does not evade the constraint. It does not limit other events of
-- the aggregate.
-- It replaces uk_outbox_invitation_created (a single event per invitation), incompatible with resending.
DROP INDEX IF EXISTS uk_outbox_invitation_created;
CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_invitation_delivery
    ON outbox_events (aggregate_id, (payload #>> '{data,expiresAt}')) NULLS NOT DISTINCT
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
