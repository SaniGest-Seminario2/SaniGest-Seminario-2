-- Constraints of products Hibernate does not express and SKU counter. Idempotent (it runs on each startup).

-- The SKU is unique within each company ignoring case. It is the real guarantee against concurrent creations: the
-- service's previous check only gives a better message.
CREATE UNIQUE INDEX IF NOT EXISTS uk_products_company_sku ON products (company_id, lower(sku));

-- List per company sorted by name.
CREATE INDEX IF NOT EXISTS ix_products_company_name ON products (company_id, lower(name));

-- Read with the point of sale scanner. It is not unique: two presentations may share a code.
CREATE INDEX IF NOT EXISTS ix_products_company_barcode ON products (company_id, lower(barcode)) WHERE barcode IS NOT NULL;

-- Last number used in the generated SKUs (PRO-007, SER-008), common to products and services.
CREATE TABLE IF NOT EXISTS product_sku_counters (
    company_id  BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_number BIGINT NOT NULL CHECK (last_number > 0)
);

-- Spring runs the script split by ';' (no DO blocks): DROP + ADD keeps it idempotent.
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_company_id_positive;
ALTER TABLE products ADD CONSTRAINT ck_products_company_id_positive CHECK (company_id > 0);

ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_amounts;
ALTER TABLE products ADD CONSTRAINT ck_products_amounts
    CHECK (cost >= 0 AND price >= 0 AND tax_rate IN (0.00, 16.00, 18.00));

-- Rate 0 used to mean exempt: the items created without tax_exempt keep that meaning.
UPDATE products SET tax_exempt = (tax_rate = 0) WHERE tax_exempt IS NULL;
ALTER TABLE products ALTER COLUMN tax_exempt SET NOT NULL;
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_tax_exempt;
ALTER TABLE products ADD CONSTRAINT ck_products_tax_exempt CHECK (NOT tax_exempt OR tax_rate = 0);

-- A service has no barcode or inventory (same rule as ProductPolicy).
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_service;
ALTER TABLE products ADD CONSTRAINT ck_products_service
    CHECK (type <> 'SERVICE' OR (barcode IS NULL AND NOT track_inventory));

-- With inventory tracking there is always stock (0 or more); without it, no inventory data.
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_inventory;
ALTER TABLE products ADD CONSTRAINT ck_products_inventory
    CHECK ((track_inventory AND current_stock IS NOT NULL AND current_stock >= 0)
        OR (NOT track_inventory AND current_stock IS NULL AND min_stock IS NULL AND max_stock IS NULL
            AND location IS NULL));

ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_stock_limits;
ALTER TABLE products ADD CONSTRAINT ck_products_stock_limits
    CHECK ((min_stock IS NULL OR min_stock >= 0) AND (max_stock IS NULL OR max_stock >= COALESCE(min_stock, 0)));
