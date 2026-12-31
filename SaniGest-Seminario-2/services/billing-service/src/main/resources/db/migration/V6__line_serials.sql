-- Serial numbers of catalog-service (there is no foreign key) that an invoice line takes, one for each unit, and those that a
-- credit note line brings back. The four tables store the same kind of line, but quotes and recurring invoices never say them.
ALTER TABLE invoice_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
ALTER TABLE credit_note_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
ALTER TABLE quote_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
ALTER TABLE recurring_invoice_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
