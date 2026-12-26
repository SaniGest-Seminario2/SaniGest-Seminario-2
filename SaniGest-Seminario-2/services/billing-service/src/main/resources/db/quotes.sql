-- Cotizaciones (docs/quote-api.md): restricciones que Hibernate no expresa. Idempotente, como invoices.sql.

-- Correlativo por empresa (QuoteNumberSequence).
CREATE TABLE IF NOT EXISTS quote_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_quotes_company_number ON quotes (company_id, number);
CREATE UNIQUE INDEX IF NOT EXISTS uk_quotes_company_idempotency_key ON quotes (company_id, idempotency_key);
CREATE INDEX IF NOT EXISTS ix_quotes_company_created_at ON quotes (company_id, created_at DESC);

-- Una cotizacion sale en una sola factura.
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoices_quote ON invoices (quote_id) WHERE quote_id IS NOT NULL;
ALTER TABLE quotes DROP CONSTRAINT IF EXISTS fk_quotes_invoice;
ALTER TABLE quotes ADD CONSTRAINT fk_quotes_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id);

ALTER TABLE quotes DROP CONSTRAINT IF EXISTS ck_quotes_values;
ALTER TABLE quotes ADD CONSTRAINT ck_quotes_values
    CHECK (company_id > 0 AND valid_until >= issue_date
        AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0);

-- EXPIRED se calcula al leer: nunca se guarda.
ALTER TABLE quotes DROP CONSTRAINT IF EXISTS ck_quotes_invoiced;
ALTER TABLE quotes ADD CONSTRAINT ck_quotes_invoiced
    CHECK (status IN ('OPEN', 'REJECTED', 'INVOICED')
        AND (status = 'INVOICED') = (invoice_id IS NOT NULL)
        AND (invoice_id IS NULL) = (invoice_number IS NULL));

ALTER TABLE quote_lines DROP CONSTRAINT IF EXISTS ck_quote_lines_values;
ALTER TABLE quote_lines ADD CONSTRAINT ck_quote_lines_values
    CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
        AND (NOT itbis_exempt OR itbis_rate = 0));
