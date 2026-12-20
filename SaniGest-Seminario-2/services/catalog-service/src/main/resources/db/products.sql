-- Restricciones de products que Hibernate no expresa y contador de SKU. Idempotente (se ejecuta en cada arranque).

-- El SKU es unico dentro de cada empresa sin distinguir mayusculas. Es la garantia real ante altas concurrentes: la
-- comprobacion previa del servicio solo da un mensaje mejor.
CREATE UNIQUE INDEX IF NOT EXISTS uk_products_company_sku ON products (company_id, lower(sku));

-- Listado por empresa ordenado por nombre.
CREATE INDEX IF NOT EXISTS ix_products_company_name ON products (company_id, lower(name));

-- Ultimo numero usado en los SKU generados (PRO-007, SER-008), comun a productos y servicios.
CREATE TABLE IF NOT EXISTS product_sku_counters (
    company_id  BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_number BIGINT NOT NULL CHECK (last_number > 0)
);

-- Spring ejecuta el script separado por ';' (sin bloques DO): DROP + ADD mantiene la idempotencia.
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_company_id_positive;
ALTER TABLE products ADD CONSTRAINT ck_products_company_id_positive CHECK (company_id > 0);

ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_amounts;
ALTER TABLE products ADD CONSTRAINT ck_products_amounts
    CHECK (cost >= 0 AND price >= 0 AND tax_rate IN (0.00, 16.00, 18.00));

-- Un servicio no tiene codigo de barras ni inventario (misma regla que ProductPolicy).
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_service;
ALTER TABLE products ADD CONSTRAINT ck_products_service
    CHECK (type <> 'SERVICE' OR (barcode IS NULL AND NOT track_inventory));

-- Con control de inventario siempre hay existencias (0 o mas); sin el, ningun dato de inventario.
ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_inventory;
ALTER TABLE products ADD CONSTRAINT ck_products_inventory
    CHECK ((track_inventory AND current_stock IS NOT NULL AND current_stock >= 0)
        OR (NOT track_inventory AND current_stock IS NULL AND min_stock IS NULL AND max_stock IS NULL
            AND location IS NULL));

ALTER TABLE products DROP CONSTRAINT IF EXISTS ck_products_stock_limits;
ALTER TABLE products ADD CONSTRAINT ck_products_stock_limits
    CHECK ((min_stock IS NULL OR min_stock >= 0) AND (max_stock IS NULL OR max_stock >= COALESCE(min_stock, 0)));
