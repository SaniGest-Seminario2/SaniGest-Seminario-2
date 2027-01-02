-- Unit of the line's quantity and cost, and how many of the product's own unit, in which its stock is counted, each one holds: 12 in a
-- box of 12. They are the catalog's when saving, so changing them there does not alter the purchase. NULL: the line has no product, or
-- it is from before it was stored, in the product's own unit.
ALTER TABLE purchase_lines ADD COLUMN unit VARCHAR(20);
ALTER TABLE purchase_lines ADD COLUMN unit_factor NUMERIC(16, 6) NOT NULL DEFAULT 1 CHECK (unit_factor > 0);
