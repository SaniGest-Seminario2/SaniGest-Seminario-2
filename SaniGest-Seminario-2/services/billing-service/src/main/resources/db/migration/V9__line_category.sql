-- Category of catalog-service (there is no foreign key) that the item had when the line was saved, for the accounting. NULL: it
-- had none, or the line is from before it was stored. The four tables store the same kind of line.
ALTER TABLE invoice_lines ADD COLUMN category_id UUID;
ALTER TABLE credit_note_lines ADD COLUMN category_id UUID;
ALTER TABLE quote_lines ADD COLUMN category_id UUID;
ALTER TABLE recurring_invoice_lines ADD COLUMN category_id UUID;
