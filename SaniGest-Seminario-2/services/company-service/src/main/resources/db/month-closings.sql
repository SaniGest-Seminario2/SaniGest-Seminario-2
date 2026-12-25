-- Cierre de mes (docs/month-close.md). Idempotente; se ejecuta en cada arranque despues de la DDL de Hibernate.

-- Cada cierre o reapertura es una fila que no cambia: la ultima de la empresa dice hasta que dia estan cerrados los libros.
CREATE TABLE IF NOT EXISTS month_closings (
    id             bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id     bigint       NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    closed         boolean      NOT NULL,
    -- Primer dia del mes que se cerro o se reabrio.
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
