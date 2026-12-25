-- Panel de plataforma (docs/platform-panel.md). Idempotente; se ejecuta en cada arranque despues de la DDL de Hibernate.

-- Quien de SaniGest consulto que, cuando y por que. Solo insercion, como audit_events Sin FK: el
-- registro sobrevive a la empresa, y por eso guarda tambien el correo y el nombre de ese momento.
CREATE TABLE IF NOT EXISTS platform_accesses (
    id             uuid         PRIMARY KEY,
    occurred_at    timestamptz  NOT NULL,
    actor_user_id  uuid         NOT NULL,
    actor_email    varchar(254) NOT NULL,
    action         varchar(40)  NOT NULL,
    company_id     bigint,
    company_name   varchar(150),
    reason         varchar(200),
    correlation_id varchar(64)
);

ALTER TABLE platform_accesses
    DROP CONSTRAINT IF EXISTS ck_platform_accesses_action,
    ADD CONSTRAINT ck_platform_accesses_action CHECK (action IN (
        'SUMMARY_VIEWED', 'COMPANIES_VIEWED', 'COMPANY_OPENED', 'PAYMENTS_VIEWED', 'ACCESSES_VIEWED',
        'COMPLIMENTARY_GRANTED', 'COMPLIMENTARY_REVOKED', 'TRIAL_EXTENDED', 'COMPANY_SUSPENDED', 'COMPANY_REACTIVATED')),
    DROP CONSTRAINT IF EXISTS ck_platform_accesses_reason,
    ADD CONSTRAINT ck_platform_accesses_reason CHECK (
        action NOT IN ('COMPANY_OPENED', 'COMPLIMENTARY_GRANTED', 'COMPLIMENTARY_REVOKED', 'TRIAL_EXTENDED',
                       'COMPANY_SUSPENDED', 'COMPANY_REACTIVATED')
        OR (company_id IS NOT NULL AND company_name IS NOT NULL AND reason IS NOT NULL));

CREATE INDEX IF NOT EXISTS ix_platform_accesses_occurred ON platform_accesses (occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_platform_accesses_actor ON platform_accesses (actor_user_id, action, occurred_at DESC);

CREATE OR REPLACE FUNCTION platform_accesses_reject_change() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    RAISE EXCEPTION ''platform_accesses es de solo insercion'' USING ERRCODE = ''insufficient_privilege'';
END;
';

DROP TRIGGER IF EXISTS trg_platform_accesses_immutable ON platform_accesses;
CREATE TRIGGER trg_platform_accesses_immutable
    BEFORE UPDATE OR DELETE ON platform_accesses
    FOR EACH ROW EXECUTE FUNCTION platform_accesses_reject_change();

DROP TRIGGER IF EXISTS trg_platform_accesses_no_truncate ON platform_accesses;
CREATE TRIGGER trg_platform_accesses_no_truncate
    BEFORE TRUNCATE ON platform_accesses
    FOR EACH STATEMENT EXECUTE FUNCTION platform_accesses_reject_change();

-- Ultima vez que alguien uso cada empresa (CompanyActivity). Aproximada: se actualiza cada pocos minutos.
CREATE TABLE IF NOT EXISTS company_activity (
    company_id   bigint      PRIMARY KEY REFERENCES companies (id) ON DELETE CASCADE,
    last_used_at timestamptz NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_subscription_payments_created ON subscription_payments (created_at DESC);
