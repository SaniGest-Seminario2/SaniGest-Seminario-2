-- Invoices: constraints Hibernate does not express. Idempotent (it runs on each startup, after Hibernate's DDL).
-- Spring runs the script split by ';' (no DO blocks): DROP + ADD keeps it idempotent.

-- Internal sequence per company (InvoiceNumberSequence).
CREATE TABLE IF NOT EXISTS invoice_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- NCF sequence per company and series (NcfSequence). range_end and expires_on are the range authorized by the DGII
-- and its expiry; NULL = no limit loaded (only the 8 digits of the format).
CREATE TABLE IF NOT EXISTS ncf_sequences (
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    series VARCHAR(3) NOT NULL,
    last_value BIGINT NOT NULL CHECK (last_value >= 0),
    range_end BIGINT CHECK (range_end IS NULL OR range_end BETWEEN 1 AND 9999999999),
    expires_on DATE,
    PRIMARY KEY (company_id, series)
);

-- Tables created before the electronic series and the loading of ranges (last_value = 0: nothing issued yet).
ALTER TABLE ncf_sequences DROP CONSTRAINT IF EXISTS ncf_sequences_series_check;
ALTER TABLE ncf_sequences ADD CONSTRAINT ncf_sequences_series_check
    CHECK (series IN ('B01', 'B02', 'B04', 'B14', 'B15', 'E31', 'E32', 'E34', 'E44', 'E45'));
ALTER TABLE ncf_sequences DROP CONSTRAINT IF EXISTS ncf_sequences_last_value_check;
ALTER TABLE ncf_sequences ADD CONSTRAINT ncf_sequences_last_value_check CHECK (last_value >= 0);
ALTER TABLE ncf_sequences DROP CONSTRAINT IF EXISTS ncf_sequences_range_end_check;
ALTER TABLE ncf_sequences ADD CONSTRAINT ncf_sequences_range_end_check
    CHECK (range_end IS NULL OR range_end BETWEEN 1 AND 9999999999);

-- Numbers voided without being used (VoidedRange). They are not undone: they are never issued or loaded again.
CREATE INDEX IF NOT EXISTS ix_ncf_voids_company_series ON ncf_voids (company_id, series, from_number);
CREATE INDEX IF NOT EXISTS ix_ncf_voids_due ON ncf_voids (next_attempt_at) WHERE next_attempt_at IS NOT NULL;
ALTER TABLE ncf_voids DROP CONSTRAINT IF EXISTS ck_ncf_voids_values;
ALTER TABLE ncf_voids ADD CONSTRAINT ck_ncf_voids_values
    CHECK (from_number >= 1 AND to_number >= from_number AND (status IS NULL) = (issuer_tax_id IS NULL));

-- Response of the simulated DGII per company (ElectronicSimulation). Development only.
CREATE TABLE IF NOT EXISTS electronic_simulations (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    result VARCHAR(30) NOT NULL
);

-- Submissions to the DGII: they share the invoice's id.
-- The id is the invoice's or the credit note's (document_type; NULL = invoice): each generated column has its FK.
ALTER TABLE electronic_invoices DROP CONSTRAINT IF EXISTS fk_electronic_invoices_invoice;
ALTER TABLE electronic_invoices ADD COLUMN IF NOT EXISTS invoice_ref UUID
    GENERATED ALWAYS AS (CASE WHEN document_type = 'CREDIT_NOTE' THEN NULL ELSE invoice_id END) STORED
    REFERENCES invoices (id) ON DELETE CASCADE;
ALTER TABLE electronic_invoices ADD COLUMN IF NOT EXISTS credit_note_ref UUID
    GENERATED ALWAYS AS (CASE WHEN document_type = 'CREDIT_NOTE' THEN invoice_id END) STORED
    REFERENCES credit_notes (id) ON DELETE CASCADE;
CREATE INDEX IF NOT EXISTS ix_electronic_invoices_due
    ON electronic_invoices (next_attempt_at) WHERE next_attempt_at IS NOT NULL;

-- Invoices issued per calendar month, for the plan's limit (InvoiceQuota).
CREATE TABLE IF NOT EXISTS invoice_usage (
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    month DATE NOT NULL,
    issued INTEGER NOT NULL CHECK (issued > 0),
    PRIMARY KEY (company_id, month)
);

-- Values of the InvoiceReceiptType enum: as with InvoiceStatus, Hibernate does not extend its own.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS invoices_receipt_type_check;
ALTER TABLE invoices ADD CONSTRAINT invoices_receipt_type_check
    CHECK (receipt_type IN ('CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL'));

-- Values of the InvoiceStatus enum. Hibernate creates invoices_status_check when creating the table, but with
-- ddl-auto=update it does not update it when values are added.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS invoices_status_check;
ALTER TABLE invoices ADD CONSTRAINT invoices_status_check CHECK (status IN ('DRAFT', 'ISSUED', 'OPENING_BALANCE'));

-- The internal number is unique within each company: final guarantee of the sequence. An opening balance carries the
-- number it had in the previous system, which may match one of our own: it is only unique per customer.
DROP INDEX IF EXISTS uk_invoices_company_number;
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoices_company_own_number ON invoices (company_id, number)
    WHERE status <> 'OPENING_BALANCE';
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoices_opening_customer_number ON invoices (company_id, customer_id, lower(number))
    WHERE status = 'OPENING_BALANCE';

-- An NCF is not repeated in the company (drafts have none).
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoices_company_ncf ON invoices (company_id, ncf) WHERE ncf IS NOT NULL;

-- Idempotent creation: the same key in the company is the same invoice (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoices_company_idempotency_key
    ON invoices (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- List per company sorted by issue date and number.
CREATE INDEX IF NOT EXISTS ix_invoices_company_issue_date
    ON invoices (company_id, issue_date DESC, number DESC);

-- Sales (docs/sale-api.md): only issued ones, by issue date.
CREATE INDEX IF NOT EXISTS ix_invoices_company_sales
    ON invoices (company_id, issue_date DESC, number DESC)
    WHERE status = 'ISSUED';

ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_company_id_positive;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_company_id_positive CHECK (company_id > 0);

ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_amounts;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_amounts
    CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0
        AND COALESCE(credited, 0) BETWEEN 0 AND total AND balance <= total - COALESCE(credited, 0));

-- Legal tip and other taxes, inside the total (same rule as InvoicePolicy). Without a value it is zero.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_taxes;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_taxes
    CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0);

-- Due date: required with CREDIT (not before the issue date); no due date with CASH (same rule as
-- InvoicePolicy).
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_due_date;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_due_date
    CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= issue_date)
        OR (payment_condition = 'CASH' AND due_date IS NULL));

-- A draft has no NCF or collection status; an issued one always does. An opening balance is a receivable without an NCF.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_issued_fields;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_issued_fields
    CHECK ((status = 'DRAFT' AND ncf IS NULL AND payment_status IS NULL)
        OR (status = 'ISSUED' AND ncf IS NOT NULL AND payment_status IS NOT NULL)
        OR (status = 'OPENING_BALANCE' AND ncf IS NULL AND payment_status IS NOT NULL AND payment_condition = 'CREDIT'));

-- NCF: series according to the receipt + 8 digits; e-NCF: + 10 digits.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_ncf_series;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_ncf_series
    CHECK (ncf IS NULL
        OR (receipt_type = 'CREDITO_FISCAL' AND ncf ~ '^(B01[0-9]{8}|E31[0-9]{10})$')
        OR (receipt_type = 'CONSUMIDOR_FINAL' AND ncf ~ '^(B02[0-9]{8}|E32[0-9]{10})$')
        OR (receipt_type = 'REGIMEN_ESPECIAL' AND ncf ~ '^(B14[0-9]{8}|E44[0-9]{10})$')
        OR (receipt_type = 'GUBERNAMENTAL' AND ncf ~ '^(B15[0-9]{8}|E45[0-9]{10})$'));

-- All but final consumer require the customer's document; a special regime does not pay ITBIS.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_tax_credit_customer;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_tax_credit_customer
    CHECK ((receipt_type = 'CONSUMIDOR_FINAL' OR customer_tax_id IS NOT NULL)
        AND (receipt_type <> 'REGIMEN_ESPECIAL' OR itbis = 0));

ALTER TABLE invoice_lines DROP CONSTRAINT IF EXISTS ck_invoice_lines_values;
ALTER TABLE invoice_lines ADD CONSTRAINT ck_invoice_lines_values
    CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
        AND (NOT itbis_exempt OR itbis_rate = 0));
