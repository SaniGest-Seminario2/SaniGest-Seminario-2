-- Cost in each product's record and the stock it was registered with: the cost of the goods the company already had when
-- it started using the system, which is in no purchase (docs/report-api.md).
CREATE TABLE product_costs (
    product_id    UUID PRIMARY KEY,
    company_id    BIGINT  NOT NULL,
    opening_stock NUMERIC NOT NULL,
    -- 0 if unknown.
    unit_cost     NUMERIC NOT NULL
);
