-- Constraints of suppliers Hibernate does not express. Idempotent (it runs on each startup).

-- The document (national ID or RNC, digits only) is unique within each company; a supplier without a document does
-- not compete.
-- It is the real guarantee against concurrent creations: the service's previous check only gives a better message.
CREATE UNIQUE INDEX IF NOT EXISTS uk_suppliers_company_tax_id
    ON suppliers (company_id, tax_id)
    WHERE tax_id IS NOT NULL;

-- Lists per company sorted by name (future GET /companies/{companyId}/suppliers).
CREATE INDEX IF NOT EXISTS ix_suppliers_company_name ON suppliers (company_id, lower(name));

-- Spring runs the script split by ';' (no DO blocks): DROP + ADD keeps it idempotent.
ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_tax_id_digits;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_tax_id_digits
    CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$');

ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_company_id_positive;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_company_id_positive CHECK (company_id > 0);

-- Credit term: 15/30/60/90 with CREDIT or BOTH; no term with CASH (same rule as SupplierPolicy).
-- The IS NOT NULL is necessary: "NULL IN (...)" is NULL and a CHECK with a NULL result is taken as
-- satisfied.
ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_credit_term;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_credit_term
    CHECK ((payment_term = 'CASH' AND credit_term_days IS NULL)
        OR (payment_term <> 'CASH' AND credit_term_days IS NOT NULL AND credit_term_days IN (15, 30, 60, 90)));
