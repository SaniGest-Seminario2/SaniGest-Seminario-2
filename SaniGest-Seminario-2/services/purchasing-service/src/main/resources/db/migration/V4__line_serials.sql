-- Serial numbers of what arrived, or of what was returned to the supplier, one for each unit. Empty: a product without them.
ALTER TABLE purchase_reception_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
ALTER TABLE supplier_note_lines ADD COLUMN serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
