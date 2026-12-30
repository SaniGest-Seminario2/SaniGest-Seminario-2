-- identity_audit_events: append-only identity audit. Idempotent; it runs on each startup after Hibernate's DDL.
-- The function's body uses single quotes (not $$) because the spring.sql.init splitter does not recognize dollar
-- quoting; the inner quotes are doubled.

CREATE OR REPLACE FUNCTION identity_audit_events_reject_change() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    RAISE EXCEPTION ''identity_audit_events es de solo insercion'' USING ERRCODE = ''insufficient_privilege'';
END;
';

DROP TRIGGER IF EXISTS trg_identity_audit_events_immutable ON identity_audit_events;
CREATE TRIGGER trg_identity_audit_events_immutable
    BEFORE UPDATE OR DELETE ON identity_audit_events
    FOR EACH ROW EXECUTE FUNCTION identity_audit_events_reject_change();

DROP TRIGGER IF EXISTS trg_identity_audit_events_no_truncate ON identity_audit_events;
CREATE TRIGGER trg_identity_audit_events_no_truncate
    BEFORE TRUNCATE ON identity_audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION identity_audit_events_reject_change();

ALTER TABLE identity_audit_events
    DROP CONSTRAINT IF EXISTS ck_identity_audit_events_action,
    ADD CONSTRAINT ck_identity_audit_events_action
        CHECK (action IN ('USER_PROVISIONED', 'PROFILE_SYNCHRONIZED', 'EMAIL_CHANGED'));
