-- Stock history per product: what the record's "Historial" tab shows. It is written in the same transaction that
-- changes products.current_stock. Idempotent: it runs on each startup, after products.sql.
CREATE TABLE IF NOT EXISTS stock_movements (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id      BIGINT NOT NULL,
    product_id      UUID NOT NULL,
    kind            VARCHAR(20) NOT NULL CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALES_INVOICE')),
    quantity        NUMERIC(16, 4) NOT NULL,
    stock_after     NUMERIC(16, 4) NOT NULL CHECK (stock_after >= 0),
    document_id     UUID,
    document_number VARCHAR(50),
    occurred_at     TIMESTAMPTZ NOT NULL
);

-- A table created before the adjustments keeps its list of values: it is replaced.
ALTER TABLE stock_movements DROP CONSTRAINT IF EXISTS stock_movements_kind_check;
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_kind_check
    CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALES_INVOICE', 'ADJUSTMENT'));

CREATE INDEX IF NOT EXISTS ix_stock_movements_product ON stock_movements (company_id, product_id, id DESC);

-- Products from before this table: they start from the stock they had. The new ones already record their initial
-- stock on creation, so this only inserts once per product.
INSERT INTO stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
SELECT p.company_id, p.id, 'OPENING', p.current_stock, p.current_stock, now()
FROM products p
WHERE p.track_inventory AND p.current_stock > 0
  AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = p.id);
