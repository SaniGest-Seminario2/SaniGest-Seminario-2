-- Restricciones de customers que Hibernate no expresa. Idempotente (se ejecuta en cada arranque).

-- El documento (cedula o RNC, solo digitos) es unico dentro de cada empresa; un cliente sin documento no compite.
-- Es la garantia real ante altas concurrentes: la comprobacion previa del servicio solo da un mensaje mejor.
CREATE UNIQUE INDEX IF NOT EXISTS uk_customers_company_tax_id
    ON customers (company_id, tax_id)
    WHERE tax_id IS NOT NULL;

-- Listados por empresa ordenados por nombre (futuro GET /companies/{companyId}/customers).
CREATE INDEX IF NOT EXISTS ix_customers_company_name ON customers (company_id, lower(full_name));

-- Spring ejecuta el script separado por ';' (sin bloques DO): DROP + ADD mantiene la idempotencia.
ALTER TABLE customers DROP CONSTRAINT IF EXISTS ck_customers_tax_id_digits;
ALTER TABLE customers ADD CONSTRAINT ck_customers_tax_id_digits
    CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$');

ALTER TABLE customers DROP CONSTRAINT IF EXISTS ck_customers_company_id_positive;
ALTER TABLE customers ADD CONSTRAINT ck_customers_company_id_positive CHECK (company_id > 0);
