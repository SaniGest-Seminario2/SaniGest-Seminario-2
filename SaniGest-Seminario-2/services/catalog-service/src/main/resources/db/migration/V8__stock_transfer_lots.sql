-- The lot a transfer takes a product from. NULL: what expires first.
ALTER TABLE stock_transfer_lines
    ADD COLUMN lot VARCHAR(60),
    ADD CONSTRAINT ck_stock_transfer_lines_lot CHECK (lot <> '');
