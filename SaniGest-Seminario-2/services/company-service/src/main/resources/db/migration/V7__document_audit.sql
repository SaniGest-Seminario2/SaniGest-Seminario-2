-- What people did to the business documents of every service, received over Kafka. Insert only, like audit_events: nobody
-- corrects the history, not even the application.
CREATE TABLE document_audit_events (
    event_id        UUID           PRIMARY KEY,
    company_id      BIGINT         NOT NULL,
    -- NULL: the system did it.
    actor_user_id   UUID,
    action          VARCHAR(20)    NOT NULL,
    document_type   VARCHAR(40)    NOT NULL,
    document_id     VARCHAR(64)    NOT NULL,
    document_number VARCHAR(60),
    occurred_at     TIMESTAMPTZ(6) NOT NULL,
    reason          VARCHAR(500),
    -- [{"field", "before", "after"}]
    changes         JSONB          NOT NULL,
    omitted_changes INT            NOT NULL,
    -- Order of arrival: two edits in the same instant keep theirs.
    arrival         BIGINT         GENERATED ALWAYS AS IDENTITY,
    -- A new value in DocumentAuditedEvent.Action is added here.
    CONSTRAINT ck_document_audit_events_action CHECK (action IN (
        'CREATED', 'UPDATED', 'DELETED', 'ISSUED', 'CREDITED', 'PAID', 'VOIDED', 'APPROVED', 'REJECTED', 'AUTHORIZED',
        'EXPORTED'))
);

CREATE INDEX ix_document_audit_events_company ON document_audit_events (company_id, occurred_at DESC);
CREATE INDEX ix_document_audit_events_document ON document_audit_events (company_id, document_type, document_id);

CREATE FUNCTION document_audit_events_reject_change() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    RAISE EXCEPTION ''document_audit_events is insert-only'' USING ERRCODE = ''insufficient_privilege'';
END;
';

CREATE TRIGGER trg_document_audit_events_immutable
    BEFORE UPDATE OR DELETE ON document_audit_events
    FOR EACH ROW EXECUTE FUNCTION document_audit_events_reject_change();

CREATE TRIGGER trg_document_audit_events_no_truncate
    BEFORE TRUNCATE ON document_audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION document_audit_events_reject_change();

-- Invalid messages (permanent): they are stored for review and the offset advances. Without a payload: only coordinates.
CREATE TABLE rejected_audit_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT          NOT NULL,
    kafka_offset BIGINT       NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);
