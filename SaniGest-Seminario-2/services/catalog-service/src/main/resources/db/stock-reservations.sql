-- Existencias apartadas por facturas que se estan emitiendo (docs/stock-movements.md). reservation_id es el eventId del
-- movimiento de stock de la factura: al aplicarlo se borra la reserva en la misma transaccion. Una reserva caducada no
-- cuenta. Idempotente: se ejecuta en cada arranque.
CREATE TABLE IF NOT EXISTS stock_reservations (
    reservation_id UUID NOT NULL,
    company_id     BIGINT NOT NULL,
    product_id     UUID NOT NULL,
    quantity       NUMERIC(16, 4) NOT NULL CHECK (quantity > 0),
    expires_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (reservation_id, product_id)
);

CREATE INDEX IF NOT EXISTS ix_stock_reservations_product ON stock_reservations (product_id);
