-- Historial de existencias por producto: lo que muestra la pestana "Historial" de la ficha. Se escribe en la misma
-- transaccion que cambia products.current_stock. Idempotente: se ejecuta en cada arranque, despues de products.sql.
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

-- Una tabla creada antes de los ajustes conserva su lista de valores: se reemplaza.
ALTER TABLE stock_movements DROP CONSTRAINT IF EXISTS stock_movements_kind_check;
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_kind_check
    CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALES_INVOICE', 'ADJUSTMENT'));

CREATE INDEX IF NOT EXISTS ix_stock_movements_product ON stock_movements (company_id, product_id, id DESC);

-- Productos anteriores a esta tabla: parten de las existencias que tenian. Los nuevos ya registran su existencia
-- inicial en el alta, asi que esto solo inserta una vez por producto.
INSERT INTO stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
SELECT p.company_id, p.id, 'OPENING', p.current_stock, p.current_stock, now()
FROM products p
WHERE p.track_inventory AND p.current_stock > 0
  AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = p.id);
