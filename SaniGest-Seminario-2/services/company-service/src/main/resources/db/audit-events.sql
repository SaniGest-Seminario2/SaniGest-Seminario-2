-- audit_events: append-only business audit. Idempotent; it runs on each startup after Hibernate's DDL.
-- The function's body uses single quotes (not $$) because the spring.sql.init splitter does not recognize dollar
-- quoting; the inner quotes are doubled.

CREATE OR REPLACE FUNCTION audit_events_reject_change() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    RAISE EXCEPTION ''audit_events es de solo insercion'' USING ERRCODE = ''insufficient_privilege'';
END;
';

DROP TRIGGER IF EXISTS trg_audit_events_immutable ON audit_events;
CREATE TRIGGER trg_audit_events_immutable
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION audit_events_reject_change();

DROP TRIGGER IF EXISTS trg_audit_events_no_truncate ON audit_events;
CREATE TRIGGER trg_audit_events_no_truncate
    BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit_events_reject_change();

ALTER TABLE audit_events
    DROP CONSTRAINT IF EXISTS ck_audit_events_outcome,
    ADD CONSTRAINT ck_audit_events_outcome CHECK (outcome IN ('SUCCESS'));

-- Hibernate creates audit_events_action_check when creating the table and ddl-auto=update does not extend it when
-- AuditAction grows: it is replaced with this constraint of our own (not destructive: it only accepts new values).
ALTER TABLE audit_events
    DROP CONSTRAINT IF EXISTS audit_events_action_check,
    DROP CONSTRAINT IF EXISTS ck_audit_events_action,
    ADD CONSTRAINT ck_audit_events_action CHECK (action IN (
        'COMPANY_CREATED', 'INVITATION_CREATED', 'INVITATION_RESENT', 'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_DECLINED',
        'MEMBER_ROLE_CHANGED', 'MEMBER_SUSPENDED', 'MEMBER_REACTIVATED', 'MEMBER_REMOVED', 'MEMBER_REJOINED',
        'OWNERSHIP_TRANSFERRED', 'COMPANY_SETTINGS_UPDATED', 'MONTH_CLOSED', 'MONTH_REOPENED', 'TAX_FILED', 'TAX_FILING_UNDONE',
        'SUBSCRIPTION_ACTIVATED', 'SUBSCRIPTION_RENEWAL_CHANGED'));
