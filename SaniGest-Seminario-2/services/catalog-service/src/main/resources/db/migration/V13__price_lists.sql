-- Prices other than the item's own, for the customers of a category or for some of them.
CREATE TABLE price_lists (
    id         UUID PRIMARY KEY,
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    name       VARCHAR(100) NOT NULL,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    -- Both included. NULL: no limit.
    valid_from DATE,
    valid_to   DATE,
    version    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_price_lists_dates CHECK (valid_from <= valid_to),
    -- Target of the foreign keys: a row can only point to a list of its own company.
    CONSTRAINT uk_price_lists_company_id UNIQUE (company_id, id)
);
-- Without accents or case, like ProductSpecifications.foldedSql.
CREATE UNIQUE INDEX uk_price_lists_name ON price_lists (company_id, translate(lower(name), 'áéíóúüñÁÉÍÓÚÜÑ', 'aeiouunaeiouun'));

CREATE TABLE price_list_items (
    list_id      UUID NOT NULL,
    position     INT NOT NULL,
    company_id   BIGINT NOT NULL,
    product_id   UUID,
    category_id  UUID,
    fixed_price  NUMERIC(15, 2) CHECK (fixed_price >= 0),
    percent      NUMERIC(6, 2) CHECK (percent BETWEEN -100 AND 1000),
    min_quantity NUMERIC(16, 4) NOT NULL DEFAULT 0 CHECK (min_quantity >= 0),
    PRIMARY KEY (list_id, position),
    CONSTRAINT ck_price_list_items_target CHECK (num_nonnulls(product_id, category_id) = 1),
    CONSTRAINT ck_price_list_items_value CHECK (num_nonnulls(fixed_price, percent) = 1),
    CONSTRAINT uk_price_list_items UNIQUE NULLS NOT DISTINCT (list_id, product_id, category_id, min_quantity),
    CONSTRAINT fk_price_list_items_list FOREIGN KEY (company_id, list_id) REFERENCES price_lists (company_id, id),
    CONSTRAINT fk_price_list_items_product FOREIGN KEY (company_id, product_id) REFERENCES products (company_id, id),
    CONSTRAINT fk_price_list_items_category FOREIGN KEY (company_id, category_id) REFERENCES product_categories (company_id, id)
);

-- Customers of customer-service (there is no foreign key). The primary keys leave each one, and each category, with one list.
CREATE TABLE price_list_customers (
    company_id  BIGINT NOT NULL,
    customer_id UUID NOT NULL,
    list_id     UUID NOT NULL,
    PRIMARY KEY (company_id, customer_id),
    CONSTRAINT fk_price_list_customers_list FOREIGN KEY (company_id, list_id) REFERENCES price_lists (company_id, id)
);
CREATE INDEX ix_price_list_customers_list ON price_list_customers (list_id);

CREATE TABLE price_list_customer_categories (
    company_id        BIGINT NOT NULL,
    customer_category VARCHAR(20) NOT NULL CHECK (customer_category IN ('REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE')),
    list_id           UUID NOT NULL,
    PRIMARY KEY (company_id, customer_category),
    CONSTRAINT fk_price_list_customer_categories_list FOREIGN KEY (company_id, list_id) REFERENCES price_lists (company_id, id)
);
