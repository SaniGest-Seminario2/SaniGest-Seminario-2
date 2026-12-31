-- Lot in which the goods of a product controlled by lot arrived, and the last day they can be sold. One line per lot. NULL: a
-- product without lots. Both tables store the same kind of line, but a supplier note never says it: what is returned leaves
-- from the lots the purchase brought.
ALTER TABLE purchase_reception_lines
    ADD COLUMN lot VARCHAR(60),
    ADD COLUMN expires_on DATE,
    ADD CONSTRAINT ck_purchase_reception_lines_lot CHECK (lot <> '' AND (lot IS NOT NULL OR expires_on IS NULL));
ALTER TABLE supplier_note_lines
    ADD COLUMN lot VARCHAR(60),
    ADD COLUMN expires_on DATE;
