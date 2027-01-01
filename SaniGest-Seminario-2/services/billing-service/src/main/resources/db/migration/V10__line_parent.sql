-- Item of catalog-service (there is no foreign key) that the one in the line was a variant of when it was saved, with its name then,
-- so that the reports can add up its variants. NULL: it was not a variant, or the line is from before it was stored. The four tables
-- store the same kind of line.
ALTER TABLE invoice_lines ADD COLUMN parent_id UUID, ADD COLUMN parent_name VARCHAR(200);
ALTER TABLE credit_note_lines ADD COLUMN parent_id UUID, ADD COLUMN parent_name VARCHAR(200);
ALTER TABLE quote_lines ADD COLUMN parent_id UUID, ADD COLUMN parent_name VARCHAR(200);
ALTER TABLE recurring_invoice_lines ADD COLUMN parent_id UUID, ADD COLUMN parent_name VARCHAR(200);
