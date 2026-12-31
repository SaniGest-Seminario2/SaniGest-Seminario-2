-- Warehouse of catalog-service (there is no foreign key) where goods enter or leave from. NULL: a document that does not
-- say it or one from before warehouses existed, whose goods are in the default one. The text purchases.warehouse stays as
-- a note: it was typed by hand and is not matched with a warehouse.
ALTER TABLE purchases ADD COLUMN warehouse_id uuid;
ALTER TABLE purchase_receptions ADD COLUMN warehouse_id uuid;
ALTER TABLE supplier_notes ADD COLUMN warehouse_id uuid;
