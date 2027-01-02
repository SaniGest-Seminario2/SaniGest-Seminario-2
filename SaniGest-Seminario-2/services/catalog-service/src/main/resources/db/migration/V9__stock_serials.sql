-- Serial numbers. A serial is a lot of a single unit: its units, reservations and movements are those of the lots. What is only
-- its own is where it is now and where it came from.
ALTER TABLE products
    DROP CONSTRAINT products_tracking_check,
    ADD CONSTRAINT products_tracking_check CHECK (tracking IN ('NONE', 'LOT', 'SERIAL')),
    -- What is given to the customer, from the date of the invoice.
    ADD COLUMN warranty_months INTEGER,
    ADD CONSTRAINT ck_products_warranty CHECK (warranty_months IS NULL OR (warranty_months BETWEEN 1 AND 120 AND tracking = 'SERIAL'));

CREATE TABLE stock_serials (
    product_id      UUID NOT NULL,
    serial          VARCHAR(60) NOT NULL CHECK (serial <> ''),
    company_id      BIGINT NOT NULL,
    status          VARCHAR(20) NOT NULL CHECK (status IN ('IN_STOCK', 'SOLD', 'RETURNED_TO_SUPPLIER', 'LOST')),
    -- NULL in stock: it is on its way to another warehouse.
    warehouse_id    UUID,
    -- The last purchase that brought it. NULL: it entered with a count.
    purchase_id     UUID,
    purchase_number VARCHAR(50),
    -- The invoice that took it, while the customer has it.
    sale_id         UUID,
    sale_number     VARCHAR(50),
    customer_id     UUID,
    warranty_until  DATE,
    updated_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (product_id, serial),
    CONSTRAINT fk_stock_serials_lot FOREIGN KEY (product_id, serial) REFERENCES product_lots (product_id, lot),
    CONSTRAINT fk_stock_serials_warehouse FOREIGN KEY (company_id, warehouse_id) REFERENCES warehouses (company_id, id),
    CONSTRAINT ck_stock_serials_warehouse CHECK (warehouse_id IS NULL OR status = 'IN_STOCK'),
    CONSTRAINT ck_stock_serials_sale CHECK (status = 'SOLD' OR (sale_id IS NULL AND customer_id IS NULL AND warranty_until IS NULL))
);
CREATE INDEX ix_stock_serials_company ON stock_serials (company_id, serial);
CREATE INDEX ix_stock_serials_warehouse ON stock_serials (company_id, warehouse_id) WHERE warehouse_id IS NOT NULL;
