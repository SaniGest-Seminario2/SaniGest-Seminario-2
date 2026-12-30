-- Schema of catalog-service when Flyway was introduced: what Hibernate and the old startup scripts had created.
-- Databases that already existed are marked as version 1 without running it (spring.flyway.baseline-on-migrate).
-- A merged migration is never edited: a mistake is fixed with another one.

-- ===== products =====
CREATE TABLE products (
    id                     UUID PRIMARY KEY,
    available_for_purchase BOOLEAN        NOT NULL,
    available_for_sale     BOOLEAN        NOT NULL,
    barcode                VARCHAR(50),
    category               VARCHAR(40),
    company_id             BIGINT         NOT NULL,
    cost                   NUMERIC(15, 2) NOT NULL,
    created_at             TIMESTAMPTZ(6) NOT NULL,
    created_by             UUID           NOT NULL,
    current_stock          NUMERIC(16, 4),
    description            VARCHAR(1000),
    location               VARCHAR(150),
    main_supplier_id       UUID,
    max_stock              NUMERIC(16, 4),
    min_stock              NUMERIC(16, 4),
    name                   VARCHAR(200)   NOT NULL,
    price                  NUMERIC(15, 2) NOT NULL,
    sku                    VARCHAR(50)    NOT NULL,
    status                 VARCHAR(20)    NOT NULL,
    tax_exempt             BOOLEAN        NOT NULL,
    tax_rate               NUMERIC(5, 2)  NOT NULL,
    track_inventory        BOOLEAN        NOT NULL,
    type                   VARCHAR(20)    NOT NULL,
    unit                   VARCHAR(20)    NOT NULL,
    updated_at             TIMESTAMPTZ(6) NOT NULL,
    version                BIGINT         NOT NULL,
    CONSTRAINT products_category_check
        CHECK (category IN ('OFFICE_SUPPLIES', 'TECHNOLOGY', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'CONSULTING',
            'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER')),
    CONSTRAINT products_status_check CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT products_type_check CHECK (type IN ('PRODUCT', 'SERVICE')),
    CONSTRAINT products_unit_check
        CHECK (unit IN ('UNIT', 'BOX', 'PACKAGE', 'POUND', 'KILOGRAM', 'LITER', 'METER', 'SERVICE', 'HOUR', 'DAY',
            'MONTH', 'PROJECT')),
    CONSTRAINT ck_products_company_id_positive CHECK (company_id > 0),
    CONSTRAINT ck_products_amounts CHECK (cost >= 0 AND price >= 0 AND tax_rate IN (0.00, 16.00, 18.00)),
    CONSTRAINT ck_products_tax_exempt CHECK (NOT tax_exempt OR tax_rate = 0),
    -- A service has no barcode or inventory (same rule as ProductPolicy).
    CONSTRAINT ck_products_service CHECK (type <> 'SERVICE' OR (barcode IS NULL AND NOT track_inventory)),
    -- With inventory tracking there is always stock (0 or more); without it, no inventory data.
    CONSTRAINT ck_products_inventory
        CHECK ((track_inventory AND current_stock IS NOT NULL AND current_stock >= 0)
            OR (NOT track_inventory AND current_stock IS NULL AND min_stock IS NULL AND max_stock IS NULL
                AND location IS NULL)),
    CONSTRAINT ck_products_stock_limits
        CHECK ((min_stock IS NULL OR min_stock >= 0) AND (max_stock IS NULL OR max_stock >= COALESCE(min_stock, 0)))
);

-- The SKU is unique within each company ignoring case. It is the real guarantee against concurrent creations: the
-- service's previous check only gives a better message.
CREATE UNIQUE INDEX uk_products_company_sku ON products (company_id, lower(sku));

-- List per company sorted by name.
CREATE INDEX ix_products_company_name ON products (company_id, lower(name));

-- Read with the point of sale scanner. It is not unique: two presentations may share a code.
CREATE INDEX ix_products_company_barcode ON products (company_id, lower(barcode)) WHERE barcode IS NOT NULL;

-- Last number used in the generated SKUs (PRO-007, SER-008), common to products and services.
CREATE TABLE product_sku_counters (
    company_id  BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_number BIGINT NOT NULL CHECK (last_number > 0)
);

-- ===== Stock =====
-- Stock history per product: what the record's "Historial" tab shows. It is written in the same transaction that
-- changes products.current_stock.
CREATE TABLE stock_movements (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id      BIGINT NOT NULL,
    product_id      UUID NOT NULL,
    kind            VARCHAR(20) NOT NULL
        CHECK (kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALES_INVOICE', 'ADJUSTMENT')),
    quantity        NUMERIC(16, 4) NOT NULL,
    stock_after     NUMERIC(16, 4) NOT NULL CHECK (stock_after >= 0),
    document_id     UUID,
    document_number VARCHAR(50),
    occurred_at     TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_stock_movements_product ON stock_movements (company_id, product_id, id DESC);

-- Inbox of the movements received from Billing and Purchasing Service through Kafka (inventory.stock-movements.v1): one
-- movement applied per eventId. It deduplicates redeliveries (the producer's outbox is at-least-once) in the same
-- transaction that updates current_stock.
CREATE TABLE processed_stock_movements (
    event_id      UUID PRIMARY KEY,
    company_id    BIGINT NOT NULL,
    source_type   VARCHAR(30) NOT NULL,
    source_id     UUID NOT NULL,
    direction     VARCHAR(10) NOT NULL,
    applied_lines INT NOT NULL,
    skipped_lines INT NOT NULL,
    clamped_lines INT NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL
);

-- Invalid messages (permanent): they are stored for review and the offset advances. Without a payload: only coordinates.
CREATE TABLE rejected_stock_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);

-- Stock set aside by invoices being issued. reservation_id is the eventId of the invoice's stock movement: when it is
-- applied the reservation is deleted in the same transaction. An expired reservation does not count.
CREATE TABLE stock_reservations (
    reservation_id UUID NOT NULL,
    company_id     BIGINT NOT NULL,
    product_id     UUID NOT NULL,
    quantity       NUMERIC(16, 4) NOT NULL CHECK (quantity > 0),
    expires_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (reservation_id, product_id)
);
CREATE INDEX ix_stock_reservations_product ON stock_reservations (product_id);

-- Stock adjustments (AJU-000001): manual corrections and physical counts. Immutable: a mistake is corrected with
-- another adjustment.
CREATE TABLE stock_adjustment_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE stock_adjustments (
    id              UUID PRIMARY KEY,
    company_id      BIGINT NOT NULL CHECK (company_id > 0),
    number          VARCHAR(20) NOT NULL,
    reason          VARCHAR(20) NOT NULL CHECK (reason IN ('COUNT', 'DAMAGE', 'LOSS', 'CORRECTION')),
    notes           VARCHAR(500),
    idempotency_key UUID NOT NULL,
    created_by      UUID NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_stock_adjustments_number UNIQUE (company_id, number),
    CONSTRAINT uk_stock_adjustments_idempotency_key UNIQUE (company_id, idempotency_key),
    CONSTRAINT ck_stock_adjustments_notes CHECK (reason = 'COUNT' OR notes IS NOT NULL)
);

-- Everything counted, also what matched: it is the evidence of the count.
CREATE TABLE stock_adjustment_lines (
    adjustment_id  UUID NOT NULL REFERENCES stock_adjustments (id),
    product_id     UUID NOT NULL,
    expected_stock NUMERIC(16, 4) NOT NULL CHECK (expected_stock >= 0),
    counted_stock  NUMERIC(16, 4) NOT NULL CHECK (counted_stock >= 0),
    PRIMARY KEY (adjustment_id, product_id)
);

-- ===== Transactional Outbox (libraries/outbox) =====
CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(100) NOT NULL,
    aggregate_id    VARCHAR(100) NOT NULL,
    event_type      VARCHAR(150) NOT NULL,
    event_version   INT NOT NULL,
    topic           VARCHAR(249) NOT NULL,
    partition_key   VARCHAR(200) NOT NULL,
    payload         JSONB NOT NULL,
    status          VARCHAR(20) NOT NULL,
    attempts        INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    locked_by       VARCHAR(100),
    locked_until    TIMESTAMPTZ,
    claim_id        UUID,
    last_error      VARCHAR(1000),
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    published_at    TIMESTAMPTZ,
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT ck_outbox_events_values
        CHECK (attempts >= 0 AND event_version > 0 AND jsonb_typeof(payload) = 'object'),
    -- Lease and claim_id exist exactly while the event is claimed.
    CONSTRAINT ck_outbox_events_claim
        CHECK ((status = 'PROCESSING' AND claim_id IS NOT NULL AND locked_by IS NOT NULL AND locked_until IS NOT NULL)
            OR (status <> 'PROCESSING' AND claim_id IS NULL AND locked_by IS NULL AND locked_until IS NULL)),
    CONSTRAINT ck_outbox_events_published CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL))
);

-- Events ready to publish, in order of arrival.
CREATE INDEX idx_outbox_pending_events ON outbox_events (next_attempt_at, created_at, id) WHERE status = 'PENDING';

-- Recovery of expired leases.
CREATE INDEX idx_outbox_processing_lease ON outbox_events (locked_until) WHERE status = 'PROCESSING';
