-- The Kardex goes by date: the movements from before the documents said theirs take the day they happened.
UPDATE stock_movements SET document_date = (occurred_at AT TIME ZONE 'America/Santo_Domingo')::date WHERE document_date IS NULL;
ALTER TABLE stock_movements ALTER COLUMN document_date SET NOT NULL;
CREATE INDEX ix_stock_movements_kardex ON stock_movements (company_id, product_id, document_date, id);

-- Revaluations (REV-000001): the unit cost of a product's stock, corrected by a person with a reason. Immutable: a mistake
-- is corrected with another one.
CREATE TABLE stock_revaluation_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE stock_revaluations (
    id                 UUID PRIMARY KEY,
    company_id         BIGINT NOT NULL CHECK (company_id > 0),
    product_id         UUID NOT NULL,
    number             VARCHAR(20) NOT NULL,
    reason             VARCHAR(500) NOT NULL,
    previous_unit_cost NUMERIC(30, 6) NOT NULL,
    unit_cost          NUMERIC(30, 6) NOT NULL CHECK (unit_cost >= 0),
    previous_value     NUMERIC(30, 2) NOT NULL,
    value              NUMERIC(30, 2) NOT NULL,
    idempotency_key    UUID NOT NULL,
    created_by         UUID NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_stock_revaluations_number UNIQUE (company_id, number),
    CONSTRAINT uk_stock_revaluations_idempotency_key UNIQUE (company_id, idempotency_key)
);
