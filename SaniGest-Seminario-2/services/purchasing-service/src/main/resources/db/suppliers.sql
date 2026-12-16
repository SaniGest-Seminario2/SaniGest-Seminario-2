-- Restricciones de suppliers que Hibernate no expresa. Idempotente (se ejecuta en cada arranque).

-- El documento (cedula o RNC, solo digitos) es unico dentro de cada empresa; un proveedor sin documento no compite.
-- Es la garantia real ante altas concurrentes: la comprobacion previa del servicio solo da un mensaje mejor.
CREATE UNIQUE INDEX IF NOT EXISTS uk_suppliers_company_tax_id
    ON suppliers (company_id, tax_id)
    WHERE tax_id IS NOT NULL;

-- Listados por empresa ordenados por nombre (futuro GET /companies/{companyId}/suppliers).
CREATE INDEX IF NOT EXISTS ix_suppliers_company_name ON suppliers (company_id, lower(name));

-- Spring ejecuta el script separado por ';' (sin bloques DO): DROP + ADD mantiene la idempotencia.
ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_tax_id_digits;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_tax_id_digits
    CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$');

ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_company_id_positive;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_company_id_positive CHECK (company_id > 0);

-- Plazo de credito: 15/30/60/90 con CREDIT o BOTH; sin plazo con CASH (misma regla que SupplierPolicy).
-- El IS NOT NULL es necesario: "NULL IN (...)" es NULL y un CHECK con resultado NULL se da por cumplido.
ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_credit_term;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_credit_term
    CHECK ((payment_term = 'CASH' AND credit_term_days IS NULL)
        OR (payment_term <> 'CASH' AND credit_term_days IS NOT NULL AND credit_term_days IN (15, 30, 60, 90)));
