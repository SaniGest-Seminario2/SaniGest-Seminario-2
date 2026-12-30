-- What a purchase costs besides its amount without ITBIS: excise tax, other fees, legal tip and ITBIS taken to cost.
-- On a line it is its share, by amount: unrounded, so that they add up to the purchase's. Earlier data did not record it.
ALTER TABLE purchases ADD COLUMN extra_cost NUMERIC(18, 2) NOT NULL DEFAULT 0;
ALTER TABLE purchase_lines ADD COLUMN extra_cost NUMERIC NOT NULL DEFAULT 0;
-- Signed, like the note's other amounts.
ALTER TABLE purchase_notes ADD COLUMN extra_cost NUMERIC(18, 2) NOT NULL DEFAULT 0;
