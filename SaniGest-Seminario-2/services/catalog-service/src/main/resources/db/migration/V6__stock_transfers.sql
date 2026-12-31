-- Transfers between warehouses (TRA-000001). What was sent and has not arrived belongs to no warehouse, but it is still the
-- company's: products.current_stock = the units of its warehouses + in_transit.
ALTER TABLE products ADD COLUMN in_transit NUMERIC(16, 4) NOT NULL DEFAULT 0 CHECK (in_transit >= 0);

ALTER TABLE stock_movements DROP CONSTRAINT stock_movements_kind_check;
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_kind_check
    CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALE', 'CUSTOMER_RETURN', 'SUPPLIER_RETURN', 'ADJUSTMENT', 'REVALUATION',
                    'TRANSFER_OUT', 'TRANSFER_IN'));

-- What is counted is never negative, but what is lost on the way is taken out of a warehouse that can owe units.
ALTER TABLE stock_adjustment_lines DROP CONSTRAINT stock_adjustment_lines_counted_stock_check;

CREATE TABLE stock_transfer_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE stock_transfers (
    id                UUID PRIMARY KEY,
    company_id        BIGINT NOT NULL CHECK (company_id > 0),
    number            VARCHAR(20) NOT NULL,
    from_warehouse_id UUID NOT NULL,
    to_warehouse_id   UUID NOT NULL,
    status            VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT', 'IN_TRANSIT', 'RECEIVED', 'CANCELLED')),
    notes             VARCHAR(500),
    -- Why it was closed with something missing, and the adjustment that took it out.
    close_reason      VARCHAR(500),
    adjustment_id     UUID REFERENCES stock_adjustments (id),
    created_by        UUID NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    sent_by           UUID,
    sent_at           TIMESTAMPTZ,
    received_at       TIMESTAMPTZ,
    version           BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_stock_transfers_number UNIQUE (company_id, number),
    CONSTRAINT fk_stock_transfers_from FOREIGN KEY (company_id, from_warehouse_id) REFERENCES warehouses (company_id, id),
    CONSTRAINT fk_stock_transfers_to FOREIGN KEY (company_id, to_warehouse_id) REFERENCES warehouses (company_id, id),
    CONSTRAINT ck_stock_transfers_warehouses CHECK (from_warehouse_id <> to_warehouse_id),
    CONSTRAINT ck_stock_transfers_dates CHECK ((status IN ('IN_TRANSIT', 'RECEIVED')) = (sent_at IS NOT NULL)
        AND (status = 'RECEIVED') = (received_at IS NOT NULL) AND (sent_at IS NULL) = (sent_by IS NULL)),
    CONSTRAINT ck_stock_transfers_missing CHECK ((close_reason IS NULL) = (adjustment_id IS NULL))
);
CREATE INDEX ix_stock_transfers_list ON stock_transfers (company_id, created_at DESC);

CREATE TABLE stock_transfer_lines (
    transfer_id UUID NOT NULL REFERENCES stock_transfers (id),
    product_id  UUID NOT NULL REFERENCES products (id),
    position    INTEGER NOT NULL,
    quantity    NUMERIC(16, 4) NOT NULL CHECK (quantity > 0),
    received    NUMERIC(16, 4) NOT NULL DEFAULT 0 CHECK (received >= 0 AND received <= quantity),
    PRIMARY KEY (transfer_id, product_id)
);

-- What was done to each transfer and by whom. Repeating a key does nothing again.
CREATE TABLE stock_transfer_actions (
    company_id      BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    transfer_id     UUID NOT NULL REFERENCES stock_transfers (id),
    action          VARCHAR(20) NOT NULL CHECK (action IN ('CREATE', 'SEND', 'RECEIVE', 'CLOSE', 'CANCEL')),
    actor           UUID NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (company_id, idempotency_key)
);
