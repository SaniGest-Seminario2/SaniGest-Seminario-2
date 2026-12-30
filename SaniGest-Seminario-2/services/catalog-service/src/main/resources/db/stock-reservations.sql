-- Stock set aside by invoices being issued (docs/stock-movements.md). reservation_id is the eventId of the invoice's
-- stock movement: when it is applied the reservation is deleted in the same transaction. An expired reservation does
-- not count. Idempotent: it runs on each startup.
CREATE TABLE IF NOT EXISTS stock_reservations (
    reservation_id UUID NOT NULL,
    company_id     BIGINT NOT NULL,
    product_id     UUID NOT NULL,
    quantity       NUMERIC(16, 4) NOT NULL CHECK (quantity > 0),
    expires_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (reservation_id, product_id)
);

CREATE INDEX IF NOT EXISTS ix_stock_reservations_product ON stock_reservations (product_id);
