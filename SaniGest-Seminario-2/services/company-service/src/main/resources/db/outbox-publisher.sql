-- outbox_events: constraints of the publisher (claims with claim_id). It runs after
-- outbox-events.sql, which is not modified. Idempotent: it deletes no rows or columns.

-- Compatibility: a PROCESSING row without claim_id can only come from a version before the publisher.
-- It is returned to PENDING (without using up attempts) so that the new policy claims it; that way it is
-- never left blocked. Valid claims always have claim_id, so in later runs it affects no row.
UPDATE outbox_events
SET status = 'PENDING', locked_by = NULL, locked_until = NULL, updated_at = now(), version = version + 1
WHERE status = 'PROCESSING' AND claim_id IS NULL;

-- claim_id exists exactly while the event is claimed (PROCESSING).
ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_claim,
    ADD CONSTRAINT ck_outbox_events_claim
        CHECK ((status = 'PROCESSING') = (claim_id IS NOT NULL));

-- A claimed or published event has counted at least one attempt.
ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_claimed_attempts,
    ADD CONSTRAINT ck_outbox_events_claimed_attempts
        CHECK (status NOT IN ('PROCESSING', 'PUBLISHED') OR attempts > 0);
