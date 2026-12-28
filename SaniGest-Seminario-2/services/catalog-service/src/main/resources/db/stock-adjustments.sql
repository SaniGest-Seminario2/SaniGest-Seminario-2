-- Ajustes de existencias (AJU-000001): correcciones manuales y conteos fisicos. Inmutables: un error se corrige con otro
-- ajuste. Idempotente: se ejecuta en cada arranque.
CREATE TABLE IF NOT EXISTS stock_adjustment_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE IF NOT EXISTS stock_adjustments (
    id              UUID PRIMARY KEY,
    company_id      BIGINT NOT NULL CHECK (company_id > 0),
    number          VARCHAR(20) NOT NULL,
    reason          VARCHAR(20) NOT NULL CHECK (reason IN ('COUNT', 'DAMAGE', 'LOSS', 'CORRECTION')),
    notes           VARCHAR(500),
    idempotency_key UUID NOT NULL,
    created_by      UUID NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_stock_adjustments_number UNIQUE (company_id, number),
    CONSTRAINT uk_stock_adjustments_idempotency_key UNIQUE (company_id, idempotency_key),
    CONSTRAINT ck_stock_adjustments_notes CHECK (reason = 'COUNT' OR notes IS NOT NULL)
);

-- Todo lo contado, tambien lo que coincidia: es la constancia del conteo.
CREATE TABLE IF NOT EXISTS stock_adjustment_lines (
    adjustment_id  UUID NOT NULL REFERENCES stock_adjustments (id),
    product_id     UUID NOT NULL,
    expected_stock NUMERIC(16, 4) NOT NULL CHECK (expected_stock >= 0),
    counted_stock  NUMERIC(16, 4) NOT NULL CHECK (counted_stock >= 0),
    PRIMARY KEY (adjustment_id, product_id)
);
