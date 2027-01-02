-- Categories and brands of each company, instead of the fixed list of products.category.

CREATE TABLE product_categories (
    id                   UUID PRIMARY KEY,
    company_id           BIGINT NOT NULL CHECK (company_id > 0),
    -- One of those every company starts with (SystemCategory). NULL: the company created it.
    system_code          VARCHAR(40),
    -- NULL: the name of the system, which each user sees in their language.
    name                 VARCHAR(100),
    -- Two levels at most: CategoryPolicy checks that the parent has no parent.
    parent_id            UUID,
    kind                 VARCHAR(10) NOT NULL CHECK (kind IN ('PRODUCT', 'SERVICE', 'BOTH')),
    -- Accounts of accounting-service (another database: there is no foreign key) for its items.
    income_account_id    UUID,
    inventory_account_id UUID,
    cost_account_id      UUID,
    active               BOOLEAN NOT NULL DEFAULT TRUE,
    version              BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_product_categories_name CHECK (name IS NOT NULL OR system_code IS NOT NULL),
    CONSTRAINT ck_product_categories_parent CHECK (parent_id <> id),
    -- Target of the foreign keys: a row can only point to a category of its own company.
    CONSTRAINT uk_product_categories_company_id UNIQUE (company_id, id),
    CONSTRAINT uk_product_categories_system_code UNIQUE (company_id, system_code),
    CONSTRAINT fk_product_categories_parent FOREIGN KEY (company_id, parent_id) REFERENCES product_categories (company_id, id)
);
-- Without accents or case, like ProductSpecifications.foldedSql.
CREATE UNIQUE INDEX uk_product_categories_name ON product_categories (company_id,
    COALESCE(parent_id, '00000000-0000-0000-0000-000000000000'), translate(lower(name), 'áéíóúüñÁÉÍÓÚÜÑ', 'aeiouunaeiouun'));

CREATE TABLE product_brands (
    id         UUID PRIMARY KEY,
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    name       VARCHAR(100) NOT NULL,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    version    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_product_brands_company_id UNIQUE (company_id, id)
);
CREATE UNIQUE INDEX uk_product_brands_name ON product_brands (company_id,
    translate(lower(name), 'áéíóúüñÁÉÍÓÚÜÑ', 'aeiouunaeiouun'));

-- Companies created later get theirs the first time they are needed (CategoryRepository.ensureSystemCategories).
INSERT INTO product_categories (id, company_id, system_code, kind)
SELECT gen_random_uuid(), companies.company_id, codes.code, codes.kind
FROM (SELECT DISTINCT company_id FROM products) companies
CROSS JOIN (VALUES ('OFFICE_SUPPLIES', 'PRODUCT'), ('TECHNOLOGY', 'PRODUCT'), ('MERCHANDISE', 'PRODUCT'),
                   ('FOOD_AND_BEVERAGES', 'PRODUCT'), ('CONSULTING', 'SERVICE'), ('MAINTENANCE', 'SERVICE'),
                   ('PROFESSIONAL_SERVICES', 'SERVICE'), ('OTHER', 'BOTH')) codes (code, kind);

ALTER TABLE products
    ADD COLUMN category_id UUID,
    ADD COLUMN brand_id UUID;
UPDATE products p SET category_id = c.id FROM product_categories c
WHERE c.company_id = p.company_id AND c.system_code = p.category;
ALTER TABLE products
    DROP COLUMN category,
    ADD CONSTRAINT fk_products_category FOREIGN KEY (company_id, category_id) REFERENCES product_categories (company_id, id),
    ADD CONSTRAINT fk_products_brand FOREIGN KEY (company_id, brand_id) REFERENCES product_brands (company_id, id);
CREATE INDEX ix_products_category ON products (company_id, category_id);
CREATE INDEX ix_products_brand ON products (company_id, brand_id) WHERE brand_id IS NOT NULL;
