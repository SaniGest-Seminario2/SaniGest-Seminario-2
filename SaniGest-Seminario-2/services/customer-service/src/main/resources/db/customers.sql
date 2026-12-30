-- Constraints of customers Hibernate does not express. Idempotent (it runs on each startup).

-- The document (national ID or RNC, digits only) is unique within each company; a customer without a document
-- does not compete.
-- It is the real guarantee against concurrent creations: the service's previous check only gives a better
-- message.
CREATE UNIQUE INDEX IF NOT EXISTS uk_customers_company_tax_id
    ON customers (company_id, tax_id)
    WHERE tax_id IS NOT NULL;

-- Lists per company sorted by name (future GET /companies/{companyId}/customers).
CREATE INDEX IF NOT EXISTS ix_customers_company_name ON customers (company_id, lower(full_name));

-- Spring runs the script split by ';' (no DO blocks): DROP + ADD keeps it idempotent.
ALTER TABLE customers DROP CONSTRAINT IF EXISTS ck_customers_tax_id_digits;
ALTER TABLE customers ADD CONSTRAINT ck_customers_tax_id_digits
    CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$');

ALTER TABLE customers DROP CONSTRAINT IF EXISTS ck_customers_company_id_positive;
ALTER TABLE customers ADD CONSTRAINT ck_customers_company_id_positive CHECK (company_id > 0);
