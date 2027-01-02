-- Lots and expiry dates. A product controlled by lot has its units of each warehouse split by lot, and they always add up to
-- stock_levels.on_hand. The lot '' holds those that entered without one, so that a document that already exists is never rejected.
ALTER TABLE products
    ADD COLUMN tracking VARCHAR(10) NOT NULL DEFAULT 'NONE' CHECK (tracking IN ('NONE', 'LOT')),
    ADD CONSTRAINT ck_products_tracking CHECK (tracking = 'NONE' OR track_inventory);

-- The expiry date belongs to the lot, wherever its units are.
CREATE TABLE product_lots (
    product_id UUID NOT NULL REFERENCES products (id),
    lot        VARCHAR(60) NOT NULL,
    expires_on DATE,
    PRIMARY KEY (product_id, lot),
    CONSTRAINT ck_product_lots_none CHECK (lot <> '' OR expires_on IS NULL)
);
CREATE INDEX ix_product_lots_expiry ON product_lots (expires_on) WHERE expires_on IS NOT NULL;

-- They never owe units: a product controlled by lot does not go below zero.
CREATE TABLE stock_lots (
    product_id   UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    lot          VARCHAR(60) NOT NULL,
    on_hand      NUMERIC(16, 4) NOT NULL CHECK (on_hand >= 0),
    PRIMARY KEY (product_id, warehouse_id, lot),
    CONSTRAINT fk_stock_lots_level FOREIGN KEY (product_id, warehouse_id)
        REFERENCES stock_levels (product_id, warehouse_id) ON DELETE CASCADE,
    CONSTRAINT fk_stock_lots_lot FOREIGN KEY (product_id, lot) REFERENCES product_lots (product_id, lot)
);

-- Which lots each movement took or brought. Signed, like the movement, and they add up to it.
CREATE TABLE stock_movement_lots (
    movement_id BIGINT NOT NULL REFERENCES stock_movements (id),
    lot         VARCHAR(60) NOT NULL,
    quantity    NUMERIC(16, 4) NOT NULL CHECK (quantity <> 0),
    PRIMARY KEY (movement_id, lot)
);

-- Which lots an invoice in progress set aside: those that its movement will take.
CREATE TABLE stock_reservation_lots (
    reservation_id UUID NOT NULL,
    product_id     UUID NOT NULL,
    lot            VARCHAR(60) NOT NULL,
    quantity       NUMERIC(16, 4) NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (reservation_id, product_id, lot),
    CONSTRAINT fk_stock_reservation_lots FOREIGN KEY (reservation_id, product_id)
        REFERENCES stock_reservations (reservation_id, product_id) ON DELETE CASCADE
);
CREATE INDEX ix_stock_reservation_lots_product ON stock_reservation_lots (product_id, lot);

-- A product controlled by lot is counted lot by lot.
ALTER TABLE stock_adjustment_lines
    ADD COLUMN lot        VARCHAR(60) NOT NULL DEFAULT '',
    -- The date given in the count, if any.
    ADD COLUMN expires_on DATE,
    DROP CONSTRAINT stock_adjustment_lines_pkey,
    ADD PRIMARY KEY (adjustment_id, product_id, lot);

ALTER TABLE stock_adjustments DROP CONSTRAINT stock_adjustments_reason_check;
ALTER TABLE stock_adjustments ADD CONSTRAINT stock_adjustments_reason_check
    CHECK (reason IN ('COUNT', 'DAMAGE', 'LOSS', 'CORRECTION', 'EXPIRED'));
