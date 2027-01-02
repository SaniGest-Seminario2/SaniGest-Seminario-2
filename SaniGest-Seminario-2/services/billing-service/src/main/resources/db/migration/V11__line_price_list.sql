-- Price list of catalog-service (there is no foreign key) that gave the unit price when the line was saved, with its name then. NULL:
-- the item's own price, or the line is from before it was stored. The four tables store the same kind of line.
ALTER TABLE invoice_lines ADD COLUMN price_list_id UUID, ADD COLUMN price_list_name VARCHAR(100);
ALTER TABLE credit_note_lines ADD COLUMN price_list_id UUID, ADD COLUMN price_list_name VARCHAR(100);
ALTER TABLE quote_lines ADD COLUMN price_list_id UUID, ADD COLUMN price_list_name VARCHAR(100);
ALTER TABLE recurring_invoice_lines ADD COLUMN price_list_id UUID, ADD COLUMN price_list_name VARCHAR(100);
