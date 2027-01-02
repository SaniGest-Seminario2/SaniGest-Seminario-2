-- Other units in which a product is bought or sold, besides its own (products.unit), in which its stock is always counted.
-- factor: how many of the product's own unit each one holds.
CREATE TABLE product_units (
    product_id   UUID NOT NULL,
    company_id   BIGINT NOT NULL,
    unit         VARCHAR(20) NOT NULL CHECK (unit IN ('UNIT', 'BOX', 'PACKAGE', 'POUND', 'KILOGRAM', 'LITER', 'METER')),
    factor       NUMERIC(16, 6) NOT NULL CHECK (factor > 0),
    barcode      VARCHAR(50),
    for_purchase BOOLEAN NOT NULL,
    for_sale     BOOLEAN NOT NULL,
    PRIMARY KEY (product_id, unit),
    CONSTRAINT fk_product_units_product FOREIGN KEY (company_id, product_id) REFERENCES products (company_id, id)
);
-- A barcode belongs to one product of the company. Those of products.barcode may be repeated from before the rule, so the two tables
-- are checked by ProductService.
CREATE UNIQUE INDEX uk_product_units_company_barcode ON product_units (company_id, lower(barcode)) WHERE barcode IS NOT NULL;
