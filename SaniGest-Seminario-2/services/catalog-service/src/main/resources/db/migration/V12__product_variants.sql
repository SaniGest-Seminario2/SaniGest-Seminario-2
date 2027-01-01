-- Variants: products of their own, each with a combination of its parent's attributes.
ALTER TABLE products
    ADD COLUMN parent_id UUID,
    -- On the parent, each attribute with all its values; on a variant, with its own one. NULL in an item without variants.
    ADD COLUMN attributes JSONB,
    ADD CONSTRAINT uk_products_company_id UNIQUE (company_id, id),
    ADD CONSTRAINT fk_products_parent FOREIGN KEY (company_id, parent_id) REFERENCES products (company_id, id),
    ADD CONSTRAINT ck_products_variant CHECK (parent_id IS NULL OR (parent_id <> id AND attributes IS NOT NULL)),
    ADD CONSTRAINT ck_products_attributes CHECK (attributes IS NULL OR jsonb_typeof(attributes) = 'array'),
    -- A parent is not stocked, sold or bought.
    ADD CONSTRAINT ck_products_parent CHECK (attributes IS NULL OR parent_id IS NOT NULL
        OR (type = 'PRODUCT' AND NOT track_inventory AND NOT available_for_sale AND NOT available_for_purchase));

-- It also finds the variants of a parent.
CREATE UNIQUE INDEX uk_products_variant ON products (parent_id, attributes) WHERE parent_id IS NOT NULL;
