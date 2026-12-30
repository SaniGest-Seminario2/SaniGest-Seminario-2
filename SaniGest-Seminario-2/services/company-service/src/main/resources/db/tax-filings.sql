-- Returns filed with the DGII (docs/tax-filings.md). Idempotent; it runs on each startup after Hibernate's DDL.

-- Each mark, or removing it, is a row that does not change: the last one for the company, the month and the form is the current
-- one.
CREATE TABLE IF NOT EXISTS tax_filings (
    id            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id    bigint      NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    -- First day of the filed month.
    month         date        NOT NULL,
    form          varchar(3)  NOT NULL,
    -- NULL = the mark was removed.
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
