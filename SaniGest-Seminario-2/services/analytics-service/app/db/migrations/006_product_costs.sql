-- Costo de la ficha de cada producto y la existencia con que se registró: el costo de la mercancía que la empresa ya tenía al
-- empezar a usar el sistema, que no está en ninguna compra (docs/report-api.md).
CREATE TABLE product_costs (
    product_id    UUID PRIMARY KEY,
    company_id    BIGINT  NOT NULL,
    opening_stock NUMERIC NOT NULL,
    -- 0 si no se conoce.
    unit_cost     NUMERIC NOT NULL
);
