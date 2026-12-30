-- Closures of invitations (company.invitation.closed v1): final mark per invitation. A delivery event that arrives
-- after the closure (concurrent outbox, retry, reprocessing) is born CANCELLED instead of being sent.
-- Identifiers only: no email, token or company name. Idempotent: it runs on each startup.
CREATE TABLE IF NOT EXISTS invitation_closures (
    invitation_id   uuid        PRIMARY KEY,
    company_id      bigint      NOT NULL,
    reason          varchar(20) NOT NULL,
    closed_at       timestamptz NOT NULL,
    source_event_id uuid        NOT NULL,
    recorded_at     timestamptz NOT NULL
);

ALTER TABLE invitation_closures
    DROP CONSTRAINT IF EXISTS ck_invitation_closures_reason,
    ADD CONSTRAINT ck_invitation_closures_reason CHECK (reason IN ('REVOKED', 'ACCEPTED', 'DECLINED'));

ALTER TABLE invitation_closures
    DROP CONSTRAINT IF EXISTS ck_invitation_closures_company_id,
    ADD CONSTRAINT ck_invitation_closures_company_id CHECK (company_id > 0);

-- Search of an invitation's notifications (closure and supersession).
CREATE INDEX IF NOT EXISTS idx_notifications_reference
    ON notifications (reference_id, type)
    WHERE reference_id IS NOT NULL;
