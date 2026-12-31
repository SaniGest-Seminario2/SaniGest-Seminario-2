-- Stock by warehouse. Every company starts with a default warehouse that holds everything it had; the total of the
-- product (products.current_stock) does not change.

CREATE TABLE warehouses (
    id         UUID PRIMARY KEY,
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    code       VARCHAR(20) NOT NULL,
    -- NULL: the name of the system ("Almacén principal"), which each user sees in their language.
    name       VARCHAR(100),
    address    VARCHAR(250),
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    version    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_warehouses_default_active CHECK (active OR NOT is_default),
    -- Target of the foreign keys: a row can only point to a warehouse of its own company.
    CONSTRAINT uk_warehouses_company_id UNIQUE (company_id, id)
);
CREATE UNIQUE INDEX uk_warehouses_company_code ON warehouses (company_id, lower(code));
CREATE UNIQUE INDEX uk_warehouses_company_name ON warehouses (company_id, lower(name));
CREATE UNIQUE INDEX uk_warehouses_company_default ON warehouses (company_id) WHERE is_default;

-- Units of a product in a warehouse. What is reserved is not stored here: it is the sum of the reservations that have
-- not expired, and a stored figure would be wrong as soon as one expires.
CREATE TABLE stock_levels (
    company_id   BIGINT NOT NULL,
    product_id   UUID NOT NULL REFERENCES products (id),
    warehouse_id UUID NOT NULL,
    on_hand      NUMERIC(16, 4) NOT NULL CHECK (on_hand >= 0),
    min_stock    NUMERIC(16, 4),
    max_stock    NUMERIC(16, 4),
    location     VARCHAR(150),
    version      BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (product_id, warehouse_id),
    CONSTRAINT fk_stock_levels_warehouse FOREIGN KEY (company_id, warehouse_id) REFERENCES warehouses (company_id, id),
    CONSTRAINT ck_stock_levels_limits
        CHECK ((min_stock IS NULL OR min_stock >= 0) AND (max_stock IS NULL OR max_stock >= COALESCE(min_stock, 0)))
);
CREATE INDEX ix_stock_levels_warehouse ON stock_levels (company_id, warehouse_id);

ALTER TABLE stock_movements ADD COLUMN warehouse_id UUID;
ALTER TABLE stock_reservations ADD COLUMN warehouse_id UUID;
ALTER TABLE stock_adjustments ADD COLUMN warehouse_id UUID;

-- Companies created later get theirs with their first product (DefaultWarehouse).
INSERT INTO warehouses (id, company_id, code, is_default)
SELECT gen_random_uuid(), company_id, 'ALM-01', TRUE
FROM (SELECT company_id FROM products
      UNION SELECT company_id FROM stock_movements
      UNION SELECT company_id FROM stock_reservations
      UNION SELECT company_id FROM stock_adjustments) companies;

INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand, min_stock, max_stock, location)
SELECT p.company_id, p.id, w.id, p.current_stock, p.min_stock, p.max_stock, p.location
FROM products p JOIN warehouses w ON w.company_id = p.company_id
WHERE p.track_inventory;

UPDATE stock_movements t SET warehouse_id = w.id FROM warehouses w WHERE w.company_id = t.company_id;
UPDATE stock_reservations t SET warehouse_id = w.id FROM warehouses w WHERE w.company_id = t.company_id;
UPDATE stock_adjustments t SET warehouse_id = w.id FROM warehouses w WHERE w.company_id = t.company_id;

ALTER TABLE stock_movements ALTER COLUMN warehouse_id SET NOT NULL,
    ADD CONSTRAINT fk_stock_movements_warehouse
        FOREIGN KEY (company_id, warehouse_id) REFERENCES warehouses (company_id, id);
ALTER TABLE stock_reservations ALTER COLUMN warehouse_id SET NOT NULL,
    ADD CONSTRAINT fk_stock_reservations_warehouse
        FOREIGN KEY (company_id, warehouse_id) REFERENCES warehouses (company_id, id);
ALTER TABLE stock_adjustments ALTER COLUMN warehouse_id SET NOT NULL,
    ADD CONSTRAINT fk_stock_adjustments_warehouse
        FOREIGN KEY (company_id, warehouse_id) REFERENCES warehouses (company_id, id);
