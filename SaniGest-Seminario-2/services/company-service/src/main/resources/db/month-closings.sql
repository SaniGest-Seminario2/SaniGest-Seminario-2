-- Month close (docs/month-close.md). Idempotent; it runs on each startup after Hibernate's DDL.

-- Each close or reopening is a row that does not change: the company's last one says up to which day the books are closed.
CREATE TABLE IF NOT EXISTS month_closings (
    id             bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id     bigint       NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    closed         boolean      NOT NULL,
    -- First day of the month that was closed or reopened.
    month          date         NOT NULL,
    closed_through date         NOT NULL,
    reason         varchar(300),
    actor_user_id  uuid         NOT NULL,
    occurred_at    timestamptz  NOT NULL
);

ALTER TABLE month_closings
    DROP CONSTRAINT IF EXISTS ck_month_closings_values,
    ADD CONSTRAINT ck_month_closings_values CHECK (
        extract(day FROM month) = 1
        AND closed_through = CASE WHEN closed THEN (month + interval '1 month')::date - 1 ELSE month - 1 END
        AND closed = (reason IS NULL));

CREATE INDEX IF NOT EXISTS ix_month_closings_company ON month_closings (company_id, id DESC);
