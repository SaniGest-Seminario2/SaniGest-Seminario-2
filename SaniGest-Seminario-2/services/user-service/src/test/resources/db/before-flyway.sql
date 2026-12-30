-- pg_dump of a database created by the last version without Flyway, plus some rows. Frozen: it is what
-- SchemaMigrationTest upgrades. The enum CHECKs are written with IN, as Hibernate created them: PostgreSQL stores
-- the text of a dump loaded again in a different form.
CREATE FUNCTION public.identity_audit_events_reject_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'identity_audit_events is insert-only' USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TABLE public.identity_audit_events (
    id uuid NOT NULL,
    action character varying(40) NOT NULL,
    changed_fields character varying(200),
    correlation_id character varying(64),
    occurred_at timestamp(6) with time zone NOT NULL,
    token_issued_at timestamp(6) with time zone,
    user_id uuid NOT NULL,
    CONSTRAINT ck_identity_audit_events_action CHECK (action IN ('USER_PROVISIONED', 'PROFILE_SYNCHRONIZED', 'EMAIL_CHANGED')),
    CONSTRAINT identity_audit_events_action_check CHECK (action IN ('USER_PROVISIONED', 'PROFILE_SYNCHRONIZED', 'EMAIL_CHANGED'))
);

CREATE TABLE public.users (
    id uuid NOT NULL,
    avatar_url character varying(500),
    created_at timestamp(6) with time zone NOT NULL,
    email character varying(254) NOT NULL,
    email_verified boolean NOT NULL,
    first_name character varying(150) NOT NULL,
    identity_issuer character varying(512) NOT NULL,
    identity_subject character varying(255) NOT NULL,
    identity_synced_at timestamp(6) with time zone,
    last_name character varying(150) NOT NULL,
    locale character varying(10),
    phone character varying(30),
    status character varying(30) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT users_status_check CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED'))
);

ALTER TABLE ONLY public.identity_audit_events
    ADD CONSTRAINT identity_audit_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uk6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uk_users_identity UNIQUE (identity_issuer, identity_subject);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

CREATE INDEX idx_identity_audit_events_user ON public.identity_audit_events USING btree (user_id, occurred_at);

CREATE INDEX idx_users_email ON public.users USING btree (email);

CREATE TRIGGER trg_identity_audit_events_immutable BEFORE DELETE OR UPDATE ON public.identity_audit_events FOR EACH ROW EXECUTE FUNCTION public.identity_audit_events_reject_change();

CREATE TRIGGER trg_identity_audit_events_no_truncate BEFORE TRUNCATE ON public.identity_audit_events FOR EACH STATEMENT EXECUTE FUNCTION public.identity_audit_events_reject_change();

INSERT INTO public.users (id, identity_issuer, identity_subject, first_name, last_name, email, email_verified, status,
                          locale, created_at, updated_at)
VALUES ('11111111-1111-1111-1111-111111111111', 'https://auth.test/realms/sanigest', 'subject-1', 'Ana', 'Prueba',
        'ana@example.test', TRUE, 'ACTIVE', 'es-DO', now(), now()),
       ('22222222-2222-2222-2222-222222222222', 'https://auth.test/realms/sanigest', 'subject-2', 'Luis', 'Prueba',
        'luis@example.test', FALSE, 'PENDING_VERIFICATION', NULL, now(), now());

INSERT INTO public.identity_audit_events (id, occurred_at, action, user_id)
VALUES ('33333333-3333-3333-3333-333333333333', now(), 'USER_PROVISIONED', '11111111-1111-1111-1111-111111111111');
