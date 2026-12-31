-- Warehouse the goods of an invoice leave from, and to which its credit notes return them. It belongs to catalog-service:
-- there is no foreign key. NULL: a draft that does not say it, an invoice without goods, or one from before warehouses
-- existed, whose goods are in the default one.
ALTER TABLE invoices ADD COLUMN warehouse_id uuid;
