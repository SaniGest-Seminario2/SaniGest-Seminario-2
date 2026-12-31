-- Value of the stock at the moving average cost, per company and product: the same in all the warehouses.
ALTER TABLE products
    ADD COLUMN inventory_value NUMERIC(30, 2) NOT NULL DEFAULT 0,
    -- The last one if there are no units left: what is sold below zero goes out at it.
    ADD COLUMN average_cost    NUMERIC(30, 6) NOT NULL DEFAULT 0;

ALTER TABLE stock_movements
    ADD COLUMN missing         NUMERIC(16, 4) CHECK (missing > 0),
    -- NULL in the movements from before the stock had a value.
    ADD COLUMN unit_cost       NUMERIC(30, 6),
    ADD COLUMN value           NUMERIC(30, 2),
    ADD COLUMN cost_difference NUMERIC(30, 2),
    ADD COLUMN value_after     NUMERIC(30, 2),
    ADD COLUMN average_after   NUMERIC(30, 6),
    ADD COLUMN document_date   DATE,
    ADD COLUMN part_id         UUID,
    ADD COLUMN part_number     VARCHAR(50);
CREATE INDEX ix_stock_movements_document ON stock_movements (product_id, document_id);

-- The returns were stored with the kind of what they return, in the opposite direction.
ALTER TABLE stock_movements DROP CONSTRAINT stock_movements_kind_check;
UPDATE stock_movements SET kind = CASE
    WHEN kind = 'SALES_INVOICE' AND quantity > 0 THEN 'CUSTOMER_RETURN'
    WHEN kind = 'SALES_INVOICE' THEN 'SALE'
    ELSE 'SUPPLIER_RETURN' END
WHERE kind = 'SALES_INVOICE' OR (kind = 'PURCHASE' AND quantity < 0);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_kind_check
    CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALE', 'CUSTOMER_RETURN', 'SUPPLIER_RETURN', 'ADJUSTMENT', 'REVALUATION'));

-- What went out beyond the stock was stored in full, although only what there was moved: the history did not add up.
UPDATE stock_movements m SET quantity = d.moved, missing = d.moved - m.quantity
FROM (SELECT id, stock_after - lag(stock_after, 1, 0) OVER (PARTITION BY product_id ORDER BY id) AS moved
      FROM stock_movements) d
WHERE d.id = m.id AND m.kind IN ('SALE', 'SUPPLIER_RETURN') AND d.moved > m.quantity AND d.moved <= 0;

-- The stock there already is takes its value from the cost of the record: a movement without units in each warehouse.
-- Without a cost there is nothing to value.
INSERT INTO stock_movements (company_id, product_id, warehouse_id, kind, quantity, stock_after, unit_cost, value,
                             cost_difference, value_after, average_after, occurred_at, document_date)
SELECT v.company_id, v.product_id, v.warehouse_id, 'REVALUATION', 0, v.current_stock, v.cost, v.value, 0,
       sum(v.value) OVER (PARTITION BY v.product_id ORDER BY v.warehouse_id), v.cost, now(),
       (now() AT TIME ZONE 'America/Santo_Domingo')::date
FROM (SELECT p.company_id, l.product_id, l.warehouse_id, p.current_stock, p.cost, round(l.on_hand * p.cost, 2) AS value
      FROM products p JOIN stock_levels l ON l.product_id = p.id
      WHERE p.cost > 0 AND l.on_hand <> 0) v
ORDER BY v.company_id, v.product_id, v.warehouse_id;

UPDATE products p SET average_cost = cost,
    inventory_value = COALESCE((SELECT sum(m.value) FROM stock_movements m WHERE m.product_id = p.id), 0)
WHERE track_inventory;
