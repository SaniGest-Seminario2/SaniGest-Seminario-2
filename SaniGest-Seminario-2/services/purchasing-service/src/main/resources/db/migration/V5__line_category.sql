-- Category of catalog-service (there is no foreign key) that the product had when the line was saved, for the accounting. NULL: it
-- had none, the line has no product, or it is from before it was stored.
ALTER TABLE purchase_lines ADD COLUMN category_id UUID;
