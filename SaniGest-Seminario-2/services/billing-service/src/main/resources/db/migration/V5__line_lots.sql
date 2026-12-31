-- Lot of catalog-service (there is no foreign key) that an invoice line takes its goods from, chosen by whoever invoices. NULL:
-- what expires first. A credit note line keeps the one of its invoice line. The four tables store the same kind of line, but
-- quotes and recurring invoices never say it: they do not take goods out.
ALTER TABLE invoice_lines ADD COLUMN lot VARCHAR(60), ADD CONSTRAINT ck_invoice_lines_lot CHECK (lot <> '');
ALTER TABLE credit_note_lines ADD COLUMN lot VARCHAR(60), ADD CONSTRAINT ck_credit_note_lines_lot CHECK (lot <> '');
ALTER TABLE quote_lines ADD COLUMN lot VARCHAR(60);
ALTER TABLE recurring_invoice_lines ADD COLUMN lot VARCHAR(60);
