-- pg_dump of a database created by the last version without Flyway, plus one row per table. Frozen: it is what
-- SchemaMigrationTest upgrades. The value lists are written with IN, as they were created: PostgreSQL stores the
-- text of a dump loaded again in a different form.
CREATE TABLE public.inbox_events (
    id uuid NOT NULL,
    aggregate_id character varying(100) NOT NULL,
    aggregate_type character varying(100) NOT NULL,
    consumer_name character varying(100) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    event_id uuid NOT NULL,
    event_type character varying(150) NOT NULL,
    event_version integer NOT NULL,
    kafka_offset bigint NOT NULL,
    last_error_code character varying(100),
    occurred_at timestamp(6) with time zone NOT NULL,
    partition_number integer NOT NULL,
    payload_fingerprint character varying(64) NOT NULL,
    processed_at timestamp(6) with time zone,
    received_at timestamp(6) with time zone NOT NULL,
    source_service character varying(100) NOT NULL,
    status character varying(20) NOT NULL,
    topic character varying(249) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_inbox_events_dates CHECK (((updated_at >= created_at) AND ((processed_at IS NULL) OR (processed_at >= created_at)))),
    CONSTRAINT ck_inbox_events_event_version CHECK ((event_version > 0)),
    CONSTRAINT ck_inbox_events_fingerprint CHECK (((payload_fingerprint)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_inbox_events_status CHECK (((((status)::text = 'PROCESSED'::text) = (processed_at IS NOT NULL)) AND (((status)::text = 'REJECTED'::text) = (last_error_code IS NOT NULL)))),
    CONSTRAINT ck_inbox_events_text_fields CHECK (((btrim((consumer_name)::text) <> ''::text) AND (btrim((event_type)::text) <> ''::text) AND (btrim((source_service)::text) <> ''::text) AND (btrim((aggregate_type)::text) <> ''::text) AND (btrim((aggregate_id)::text) <> ''::text))),
    CONSTRAINT ck_inbox_events_transport CHECK (((partition_number >= 0) AND (kafka_offset >= 0) AND (btrim((topic)::text) <> ''::text))),
    CONSTRAINT inbox_events_status_check CHECK ((status IN ('RECEIVED', 'PROCESSED', 'REJECTED')))
);

CREATE TABLE public.invitation_closures (
    invitation_id uuid NOT NULL,
    company_id bigint NOT NULL,
    reason character varying(20) NOT NULL,
    closed_at timestamp with time zone NOT NULL,
    source_event_id uuid NOT NULL,
    recorded_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_invitation_closures_company_id CHECK ((company_id > 0)),
    CONSTRAINT ck_invitation_closures_reason CHECK ((reason IN ('REVOKED', 'ACCEPTED', 'DECLINED')))
);

CREATE TABLE public.notification_payloads (
    notification_id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    payload_version integer NOT NULL,
    protected_data jsonb,
    template_data jsonb NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_notification_payloads_dates CHECK ((updated_at >= created_at)),
    CONSTRAINT ck_notification_payloads_json CHECK (((jsonb_typeof(template_data) = 'object'::text) AND ((protected_data IS NULL) OR (jsonb_typeof(protected_data) = 'object'::text)))),
    CONSTRAINT ck_notification_payloads_version CHECK ((payload_version > 0))
);

CREATE TABLE public.notifications (
    id uuid NOT NULL,
    attempts integer NOT NULL,
    channel character varying(20) NOT NULL,
    claim_id uuid,
    company_id bigint,
    correlation_id character varying(100),
    created_at timestamp(6) with time zone NOT NULL,
    delivery_started_at timestamp(6) with time zone,
    expires_at timestamp(6) with time zone,
    last_error_code character varying(100),
    locked_by character varying(100),
    locked_until timestamp(6) with time zone,
    next_attempt_at timestamp(6) with time zone NOT NULL,
    recipient character varying(254) NOT NULL,
    reference_id character varying(100),
    sent_at timestamp(6) with time zone,
    smtp_message_id character varying(255),
    source_event_id uuid NOT NULL,
    source_service character varying(100) NOT NULL,
    status character varying(20) NOT NULL,
    template_key character varying(100) NOT NULL,
    template_version integer NOT NULL,
    type character varying(50) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_notifications_attempts CHECK ((attempts >= 0)),
    CONSTRAINT ck_notifications_claim CHECK (((((status)::text = 'PROCESSING'::text) AND (locked_by IS NOT NULL) AND (locked_until IS NOT NULL) AND (claim_id IS NOT NULL)) OR (((status)::text <> 'PROCESSING'::text) AND (locked_by IS NULL) AND (locked_until IS NULL) AND (claim_id IS NULL)))),
    CONSTRAINT ck_notifications_claimed_attempts CHECK (((status NOT IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN')) OR (attempts > 0))),
    CONSTRAINT ck_notifications_company_id CHECK (((company_id IS NULL) OR (company_id > 0))),
    CONSTRAINT ck_notifications_dates CHECK (((updated_at >= created_at) AND ((expires_at IS NULL) OR (expires_at > created_at) OR ((status)::text = 'EXPIRED'::text)) AND ((sent_at IS NULL) OR (sent_at >= created_at)))),
    CONSTRAINT ck_notifications_delivery_started CHECK ((((delivery_started_at IS NULL) OR (status IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN', 'FAILED'))) AND (((status)::text <> 'DELIVERY_UNKNOWN'::text) OR (delivery_started_at IS NOT NULL)) AND ((delivery_started_at IS NULL) OR (delivery_started_at >= created_at)))),
    CONSTRAINT ck_notifications_sent CHECK ((((status)::text = 'SENT'::text) = (sent_at IS NOT NULL))),
    CONSTRAINT ck_notifications_smtp_message_id CHECK (((smtp_message_id IS NULL) OR ((status IN ('SENT', 'DELIVERY_UNKNOWN')) AND (btrim((smtp_message_id)::text) <> ''::text)))),
    CONSTRAINT ck_notifications_template_version CHECK ((template_version > 0)),
    CONSTRAINT ck_notifications_text_fields CHECK (((btrim((source_service)::text) <> ''::text) AND (btrim((recipient)::text) <> ''::text) AND (btrim((template_key)::text) <> ''::text) AND ((reference_id IS NULL) OR (btrim((reference_id)::text) <> ''::text)) AND ((correlation_id IS NULL) OR (btrim((correlation_id)::text) <> ''::text)))),
    CONSTRAINT notifications_channel_check CHECK (((channel)::text = 'EMAIL'::text)),
    CONSTRAINT notifications_status_check CHECK ((status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'CANCELLED', 'EXPIRED', 'DELIVERY_UNKNOWN'))),
    CONSTRAINT notifications_type_check CHECK ((type IN ('COMPANY_INVITATION', 'INVOICE_ISSUED', 'SUBSCRIPTION_NOTICE', 'COLLECTION_REMINDER')))
);

CREATE TABLE public.rejected_kafka_messages (
    id uuid NOT NULL,
    consumer_name character varying(100) NOT NULL,
    error_code character varying(100) NOT NULL,
    event_id uuid,
    kafka_offset bigint NOT NULL,
    partition_number integer NOT NULL,
    payload_bytes integer NOT NULL,
    payload_fingerprint character varying(64),
    raw_payload_sha256 character varying(64),
    received_at timestamp(6) with time zone NOT NULL,
    record_timestamp timestamp(6) with time zone NOT NULL,
    rejected_at timestamp(6) with time zone NOT NULL,
    topic character varying(249) NOT NULL,
    CONSTRAINT ck_rejected_kafka_messages_error_code CHECK ((btrim((error_code)::text) <> ''::text)),
    CONSTRAINT ck_rejected_kafka_messages_hashes CHECK ((((payload_fingerprint IS NULL) OR ((payload_fingerprint)::text ~ '^[0-9a-f]{64}$'::text)) AND ((raw_payload_sha256 IS NULL) OR ((raw_payload_sha256)::text ~ '^[0-9a-f]{64}$'::text)))),
    CONSTRAINT ck_rejected_kafka_messages_transport CHECK (((partition_number >= 0) AND (kafka_offset >= 0) AND (payload_bytes >= 0) AND (btrim((topic)::text) <> ''::text) AND (btrim((consumer_name)::text) <> ''::text)))
);

ALTER TABLE ONLY public.inbox_events
    ADD CONSTRAINT inbox_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.invitation_closures
    ADD CONSTRAINT invitation_closures_pkey PRIMARY KEY (invitation_id);

ALTER TABLE ONLY public.notification_payloads
    ADD CONSTRAINT notification_payloads_pkey PRIMARY KEY (notification_id);

ALTER TABLE ONLY public.notifications
    ADD CONSTRAINT notifications_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.rejected_kafka_messages
    ADD CONSTRAINT rejected_kafka_messages_pkey PRIMARY KEY (id);

CREATE INDEX idx_notification_payloads_protected ON public.notification_payloads USING btree (notification_id) WHERE (protected_data IS NOT NULL);

CREATE INDEX idx_notifications_pending ON public.notifications USING btree (next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text);

CREATE INDEX idx_notifications_processing_lease ON public.notifications USING btree (locked_until) WHERE ((status)::text = 'PROCESSING'::text);

CREATE INDEX idx_notifications_reference ON public.notifications USING btree (reference_id, type) WHERE (reference_id IS NOT NULL);

CREATE INDEX idx_rejected_kafka_messages_event ON public.rejected_kafka_messages USING btree (event_id) WHERE (event_id IS NOT NULL);

CREATE UNIQUE INDEX uk_inbox_events_consumer_event ON public.inbox_events USING btree (consumer_name, event_id);

CREATE UNIQUE INDEX uk_notifications_source_delivery ON public.notifications USING btree (source_event_id, type, channel, recipient);

CREATE UNIQUE INDEX uk_rejected_kafka_messages_record ON public.rejected_kafka_messages USING btree (consumer_name, topic, partition_number, kafka_offset);

ALTER TABLE ONLY public.notification_payloads
    ADD CONSTRAINT fk_notification_payloads_notification FOREIGN KEY (notification_id) REFERENCES public.notifications(id) ON DELETE CASCADE;

INSERT INTO public.notifications (id, attempts, channel, company_id, created_at, next_attempt_at, recipient, sent_at,
                                  source_event_id, source_service, status, template_key, template_version, type,
                                  updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 1, 'EMAIL', 7, now(), now(), 'ana@example.test', now(),
        '22222222-2222-2222-2222-222222222222', 'billing-service', 'SENT', 'invoice-issued', 1, 'INVOICE_ISSUED', now(), 2);

INSERT INTO public.notification_payloads (notification_id, created_at, payload_version, template_data, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', now(), 1, '{"invoiceNumber": "FV-1"}', now(), 0);

INSERT INTO public.inbox_events (id, aggregate_id, aggregate_type, consumer_name, created_at, event_id, event_type,
                                 event_version, kafka_offset, occurred_at, partition_number, payload_fingerprint,
                                 processed_at, received_at, source_service, status, topic, updated_at, version)
VALUES ('33333333-3333-3333-3333-333333333333', '1', 'invoice', 'test-consumer', now(),
        '22222222-2222-2222-2222-222222222222', 'billing.invoice.issued', 1, 0, now(), 0, 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
        now(), now(), 'billing-service', 'PROCESSED', 'billing.invoice-notifications.v1', now(), 1);

INSERT INTO public.rejected_kafka_messages (id, consumer_name, error_code, kafka_offset, partition_number,
                                            payload_bytes, received_at, record_timestamp, rejected_at, topic)
VALUES ('44444444-4444-4444-4444-444444444444', 'test-consumer', 'INVALID_JSON', 1, 0, 10, now(), now(), now(),
        'billing.invoice-notifications.v1');

INSERT INTO public.invitation_closures (invitation_id, company_id, reason, closed_at, source_event_id, recorded_at)
VALUES ('55555555-5555-5555-5555-555555555555', 7, 'REVOKED', now(), '66666666-6666-6666-6666-666666666666', now());
