-- How many of the product's own unit, in which its stock is counted, each one of the line's holds: 12 in a box of 12. It is the
-- catalog's when saving, so changing it there does not alter the document. 1: the line is in the product's own unit, like all those
-- from before.
ALTER TABLE invoice_lines ADD COLUMN unit_factor NUMERIC(16, 6) NOT NULL DEFAULT 1 CHECK (unit_factor > 0);
ALTER TABLE credit_note_lines ADD COLUMN unit_factor NUMERIC(16, 6) NOT NULL DEFAULT 1 CHECK (unit_factor > 0);
ALTER TABLE quote_lines ADD COLUMN unit_factor NUMERIC(16, 6) NOT NULL DEFAULT 1 CHECK (unit_factor > 0);
ALTER TABLE recurring_invoice_lines ADD COLUMN unit_factor NUMERIC(16, 6) NOT NULL DEFAULT 1 CHECK (unit_factor > 0);
