-- Declaraciones presentadas a la DGII (docs/tax-filings.md). Idempotente; se ejecuta en cada arranque despues de la DDL de Hibernate.

-- Cada marca, o quitarla, es una fila que no cambia: la ultima de la empresa, el mes y el formato es la vigente.
CREATE TABLE IF NOT EXISTS tax_filings (
    id            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id    bigint      NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    -- Primer dia del mes declarado.
    month         date        NOT NULL,
    form          varchar(3)  NOT NULL,
    -- NULL = se quito la marca.
    filed_on      date,
    actor_user_id uuid        NOT NULL,
    occurred_at   timestamptz NOT NULL
);

ALTER TABLE tax_filings
    DROP CONSTRAINT IF EXISTS ck_tax_filings_values,
    ADD CONSTRAINT ck_tax_filings_values CHECK (
        extract(day FROM month) = 1
        AND form IN ('606', '607', '608', 'IT1')
        AND (filed_on IS NULL OR filed_on >= month + interval '1 month'));

CREATE INDEX IF NOT EXISTS ix_tax_filings_company_month ON tax_filings (company_id, month, form, id DESC);
