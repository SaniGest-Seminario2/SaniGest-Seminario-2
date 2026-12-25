-- Suscripciones (docs/subscriptions.md). Idempotente; se ejecuta en cada arranque despues de la DDL de Hibernate.

-- Una sola prueba gratis por RNC o cedula. Sin FK: borrar la empresa no devuelve la prueba.
CREATE TABLE IF NOT EXISTS subscription_trials (
    tax_id     varchar(11) PRIMARY KEY,
    company_id bigint      NOT NULL,
    started_at timestamptz NOT NULL DEFAULT now()
);

-- Preguntas al asistente por mes calendario.
CREATE TABLE IF NOT EXISTS assistant_usage (
    company_id bigint  NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    month      date    NOT NULL,
    questions  integer NOT NULL CHECK (questions >= 0),
    PRIMARY KEY (company_id, month)
);

ALTER TABLE company_subscriptions
    DROP CONSTRAINT IF EXISTS fk_company_subscriptions_company,
    ADD CONSTRAINT fk_company_subscriptions_company
        FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE,
    DROP CONSTRAINT IF EXISTS ck_company_subscriptions_values,
    ADD CONSTRAINT ck_company_subscriptions_values CHECK (
        grace_until >= period_end
        AND failed_renewals >= 0
        AND (next_charge_at IS NULL OR (paid AND auto_renew AND card_token IS NOT NULL)));

-- El CHECK que genera Hibernate no se amplia al anadir un aviso nuevo y lo rechazaria.
ALTER TABLE company_subscriptions DROP CONSTRAINT IF EXISTS company_subscriptions_last_notice_check;

CREATE INDEX IF NOT EXISTS ix_company_subscriptions_next_charge
    ON company_subscriptions (next_charge_at) WHERE next_charge_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_subscription_payments_company
    ON subscription_payments (company_id, created_at DESC);

ALTER TABLE subscription_payments
    DROP CONSTRAINT IF EXISTS ck_subscription_payments_values,
    ADD CONSTRAINT ck_subscription_payments_values CHECK (amount > 0 AND approved = (reference IS NOT NULL));
