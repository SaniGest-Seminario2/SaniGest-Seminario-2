-- A company can let its stock go below zero (inventory.allowNegativeStock, in company-service). A constraint cannot tell
-- one company from another: StockMovementService stops the others at zero, and reservations do not let them get there.
ALTER TABLE products DROP CONSTRAINT ck_products_inventory;
ALTER TABLE products ADD CONSTRAINT ck_products_inventory
    CHECK ((track_inventory AND current_stock IS NOT NULL)
        OR (NOT track_inventory AND current_stock IS NULL AND min_stock IS NULL AND max_stock IS NULL AND location IS NULL));
ALTER TABLE stock_levels DROP CONSTRAINT stock_levels_on_hand_check;
ALTER TABLE stock_movements DROP CONSTRAINT stock_movements_stock_after_check;
-- What is counted is never negative; what the system had, it can be.
ALTER TABLE stock_adjustment_lines DROP CONSTRAINT stock_adjustment_lines_expected_stock_check;
