-- Schema of customers when Flyway was introduced: what Hibernate and the old startup script had created.
-- Databases that already existed are marked as version 1 without running it (spring.flyway.baseline-on-migrate).
-- A merged migration is never edited: a mistake is fixed with another one.
CREATE TABLE customers (
    id                  UUID PRIMARY KEY,
    address             VARCHAR(300),
    category            VARCHAR(20)    NOT NULL,
    company_id          BIGINT         NOT NULL,
    country             VARCHAR(100)   NOT NULL,
    created_at          TIMESTAMPTZ(6) NOT NULL,
    created_by          UUID           NOT NULL,
    customer_type       VARCHAR(20)    NOT NULL,
    email               VARCHAR(254),
    fiscal_receipt_type VARCHAR(20)    NOT NULL,
    full_name           VARCHAR(200)   NOT NULL,
    municipality        VARCHAR(100),
    notes               VARCHAR(1000),
    payment_term        VARCHAR(20)    NOT NULL,
    primary_phone       VARCHAR(20),
    province            VARCHAR(100),
    secondary_phone     VARCHAR(20),
    status              VARCHAR(20)    NOT NULL,
    tax_id              VARCHAR(11),
    updated_at          TIMESTAMPTZ(6) NOT NULL,
    version             BIGINT         NOT NULL,
    CONSTRAINT ck_customers_company_id_positive CHECK (company_id > 0),
    CONSTRAINT ck_customers_tax_id_digits CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$'),
    CONSTRAINT customers_category_check CHECK (category IN ('REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE')),
    CONSTRAINT customers_customer_type_check CHECK (customer_type IN ('INDIVIDUAL', 'LEGAL_ENTITY')),
    CONSTRAINT customers_fiscal_receipt_type_check
        CHECK (fiscal_receipt_type IN ('FINAL_CONSUMER', 'TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL')),
    CONSTRAINT customers_payment_term_check CHECK (payment_term IN ('CASH', 'CREDIT', 'BOTH')),
    CONSTRAINT customers_status_check CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

-- The document (national ID or RNC, digits only) is unique within each company; a customer without a document
-- does not compete. It is the real guarantee against concurrent creations: the service's previous check only gives
-- a better message.
CREATE UNIQUE INDEX uk_customers_company_tax_id ON customers (company_id, tax_id) WHERE tax_id IS NOT NULL;

-- Lists per company sorted by name.
CREATE INDEX ix_customers_company_name ON customers (company_id, lower(full_name));
