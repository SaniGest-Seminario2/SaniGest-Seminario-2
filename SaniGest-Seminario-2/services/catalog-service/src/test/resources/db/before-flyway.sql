-- pg_dump of a database created by the last version without Flyway, plus some rows. Frozen: it is what
-- SchemaMigrationTest upgrades. The value lists are written with IN, as they were created: PostgreSQL stores the
-- text of a dump loaded again in a different form.
CREATE TABLE public.outbox_events (
    id uuid NOT NULL,
    aggregate_type character varying(100) NOT NULL,
    aggregate_id character varying(100) NOT NULL,
    event_type character varying(150) NOT NULL,
    event_version integer NOT NULL,
    topic character varying(249) NOT NULL,
    partition_key character varying(200) NOT NULL,
    payload jsonb NOT NULL,
    status character varying(20) NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone NOT NULL,
    locked_by character varying(100),
    locked_until timestamp with time zone,
    claim_id uuid,
    last_error character varying(1000),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    published_at timestamp with time zone,
    CONSTRAINT ck_outbox_events_claim CHECK (((((status)::text = 'PROCESSING'::text) AND (claim_id IS NOT NULL) AND (locked_by IS NOT NULL) AND (locked_until IS NOT NULL)) OR (((status)::text <> 'PROCESSING'::text) AND (claim_id IS NULL) AND (locked_by IS NULL) AND (locked_until IS NULL)))),
    CONSTRAINT ck_outbox_events_published CHECK ((((status)::text = 'PUBLISHED'::text) = (published_at IS NOT NULL))),
    CONSTRAINT ck_outbox_events_status CHECK ((status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED'))),
    CONSTRAINT ck_outbox_events_values CHECK (((attempts >= 0) AND (event_version > 0) AND (jsonb_typeof(payload) = 'object'::text)))
);

CREATE TABLE public.processed_stock_movements (
    event_id uuid NOT NULL,
    company_id bigint NOT NULL,
    source_type character varying(30) NOT NULL,
    source_id uuid NOT NULL,
    direction character varying(10) NOT NULL,
    applied_lines integer NOT NULL,
    skipped_lines integer NOT NULL,
    clamped_lines integer NOT NULL,
    processed_at timestamp with time zone NOT NULL
);

CREATE TABLE public.product_sku_counters (
    company_id bigint NOT NULL,
    last_number bigint NOT NULL,
    CONSTRAINT product_sku_counters_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT product_sku_counters_last_number_check CHECK ((last_number > 0))
);

CREATE TABLE public.products (
    id uuid NOT NULL,
    available_for_purchase boolean NOT NULL,
    available_for_sale boolean NOT NULL,
    barcode character varying(50),
    category character varying(40),
    company_id bigint NOT NULL,
    cost numeric(15,2) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    current_stock numeric(16,4),
    description character varying(1000),
    location character varying(150),
    main_supplier_id uuid,
    max_stock numeric(16,4),
    min_stock numeric(16,4),
    name character varying(200) NOT NULL,
    price numeric(15,2) NOT NULL,
    sku character varying(50) NOT NULL,
    status character varying(20) NOT NULL,
    tax_exempt boolean NOT NULL,
    tax_rate numeric(5,2) NOT NULL,
    track_inventory boolean NOT NULL,
    type character varying(20) NOT NULL,
    unit character varying(20) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_products_amounts CHECK (((cost >= (0)::numeric) AND (price >= (0)::numeric) AND (tax_rate = ANY (ARRAY[0.00, 16.00, 18.00])))),
    CONSTRAINT ck_products_company_id_positive CHECK ((company_id > 0)),
    CONSTRAINT ck_products_inventory CHECK (((track_inventory AND (current_stock IS NOT NULL) AND (current_stock >= (0)::numeric)) OR ((NOT track_inventory) AND (current_stock IS NULL) AND (min_stock IS NULL) AND (max_stock IS NULL) AND (location IS NULL)))),
    CONSTRAINT ck_products_service CHECK ((((type)::text <> 'SERVICE'::text) OR ((barcode IS NULL) AND (NOT track_inventory)))),
    CONSTRAINT ck_products_stock_limits CHECK ((((min_stock IS NULL) OR (min_stock >= (0)::numeric)) AND ((max_stock IS NULL) OR (max_stock >= COALESCE(min_stock, (0)::numeric))))),
    CONSTRAINT ck_products_tax_exempt CHECK (((NOT tax_exempt) OR (tax_rate = (0)::numeric))),
    CONSTRAINT products_category_check CHECK ((category IN ('OFFICE_SUPPLIES', 'TECHNOLOGY', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'CONSULTING', 'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER'))),
    CONSTRAINT products_status_check CHECK ((status IN ('ACTIVE', 'INACTIVE'))),
    CONSTRAINT products_type_check CHECK ((type IN ('PRODUCT', 'SERVICE'))),
    CONSTRAINT products_unit_check CHECK ((unit IN ('UNIT', 'BOX', 'PACKAGE', 'POUND', 'KILOGRAM', 'LITER', 'METER', 'SERVICE', 'HOUR', 'DAY', 'MONTH', 'PROJECT')))
);

CREATE TABLE public.rejected_stock_messages (
    topic character varying(249) NOT NULL,
    partition_no integer NOT NULL,
    kafka_offset bigint NOT NULL,
    event_id character varying(100),
    reason character varying(200) NOT NULL,
    received_at timestamp with time zone NOT NULL
);

CREATE TABLE public.stock_adjustment_lines (
    adjustment_id uuid NOT NULL,
    product_id uuid NOT NULL,
    expected_stock numeric(16,4) NOT NULL,
    counted_stock numeric(16,4) NOT NULL,
    CONSTRAINT stock_adjustment_lines_counted_stock_check CHECK ((counted_stock >= (0)::numeric)),
    CONSTRAINT stock_adjustment_lines_expected_stock_check CHECK ((expected_stock >= (0)::numeric))
);

CREATE TABLE public.stock_adjustment_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT stock_adjustment_sequences_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT stock_adjustment_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.stock_adjustments (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    number character varying(20) NOT NULL,
    reason character varying(20) NOT NULL,
    notes character varying(500),
    idempotency_key uuid NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_stock_adjustments_notes CHECK ((((reason)::text = 'COUNT'::text) OR (notes IS NOT NULL))),
    CONSTRAINT stock_adjustments_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT stock_adjustments_reason_check CHECK ((reason IN ('COUNT', 'DAMAGE', 'LOSS', 'CORRECTION')))
);

CREATE TABLE public.stock_movements (
    id bigint NOT NULL,
    company_id bigint NOT NULL,
    product_id uuid NOT NULL,
    kind character varying(20) NOT NULL,
    quantity numeric(16,4) NOT NULL,
    stock_after numeric(16,4) NOT NULL,
    document_id uuid,
    document_number character varying(50),
    occurred_at timestamp with time zone NOT NULL,
    CONSTRAINT stock_movements_kind_check CHECK ((kind IN ('INITIAL', 'OPENING', 'PURCHASE', 'SALES_INVOICE', 'ADJUSTMENT'))),
    CONSTRAINT stock_movements_stock_after_check CHECK ((stock_after >= (0)::numeric))
);

ALTER TABLE public.stock_movements ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.stock_movements_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.stock_reservations (
    reservation_id uuid NOT NULL,
    company_id bigint NOT NULL,
    product_id uuid NOT NULL,
    quantity numeric(16,4) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    CONSTRAINT stock_reservations_quantity_check CHECK ((quantity > (0)::numeric))
);

ALTER TABLE ONLY public.outbox_events
    ADD CONSTRAINT outbox_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.processed_stock_movements
    ADD CONSTRAINT processed_stock_movements_pkey PRIMARY KEY (event_id);

ALTER TABLE ONLY public.product_sku_counters
    ADD CONSTRAINT product_sku_counters_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.rejected_stock_messages
    ADD CONSTRAINT rejected_stock_messages_pkey PRIMARY KEY (topic, partition_no, kafka_offset);

ALTER TABLE ONLY public.stock_adjustment_lines
    ADD CONSTRAINT stock_adjustment_lines_pkey PRIMARY KEY (adjustment_id, product_id);

ALTER TABLE ONLY public.stock_adjustment_sequences
    ADD CONSTRAINT stock_adjustment_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.stock_adjustments
    ADD CONSTRAINT stock_adjustments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.stock_movements
    ADD CONSTRAINT stock_movements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.stock_reservations
    ADD CONSTRAINT stock_reservations_pkey PRIMARY KEY (reservation_id, product_id);

ALTER TABLE ONLY public.stock_adjustments
    ADD CONSTRAINT uk_stock_adjustments_idempotency_key UNIQUE (company_id, idempotency_key);

ALTER TABLE ONLY public.stock_adjustments
    ADD CONSTRAINT uk_stock_adjustments_number UNIQUE (company_id, number);

CREATE INDEX idx_outbox_pending_events ON public.outbox_events USING btree (next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text);

CREATE INDEX idx_outbox_processing_lease ON public.outbox_events USING btree (locked_until) WHERE ((status)::text = 'PROCESSING'::text);

CREATE INDEX ix_products_company_barcode ON public.products USING btree (company_id, lower((barcode)::text)) WHERE (barcode IS NOT NULL);

CREATE INDEX ix_products_company_name ON public.products USING btree (company_id, lower((name)::text));

CREATE INDEX ix_stock_movements_product ON public.stock_movements USING btree (company_id, product_id, id DESC);

CREATE INDEX ix_stock_reservations_product ON public.stock_reservations USING btree (product_id);

CREATE UNIQUE INDEX uk_products_company_sku ON public.products USING btree (company_id, lower((sku)::text));

ALTER TABLE ONLY public.stock_adjustment_lines
    ADD CONSTRAINT stock_adjustment_lines_adjustment_id_fkey FOREIGN KEY (adjustment_id) REFERENCES public.stock_adjustments(id);

INSERT INTO public.products (id, company_id, type, name, sku, unit, cost, price, tax_rate, tax_exempt, track_inventory,
                             current_stock, min_stock, available_for_sale, available_for_purchase, status, created_by,
                             created_at, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'PRODUCT', 'Tinta', 'TIN-1', 'UNIT', 100, 150, 18, FALSE, TRUE,
        4, 1, TRUE, TRUE, 'ACTIVE', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 1),
       ('22222222-2222-2222-2222-222222222222', 10, 'SERVICE', 'Consulta', 'SER-002', 'HOUR', 0, 900, 0, TRUE, FALSE,
        NULL, NULL, TRUE, FALSE, 'ACTIVE', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 0);

INSERT INTO public.product_sku_counters (company_id, last_number) VALUES (10, 2);

INSERT INTO public.stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
VALUES (10, '11111111-1111-1111-1111-111111111111', 'INITIAL', 5, 5, now()),
       (10, '11111111-1111-1111-1111-111111111111', 'ADJUSTMENT', -1, 4, now());

INSERT INTO public.stock_adjustment_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.stock_adjustments (id, company_id, number, reason, idempotency_key, created_by, created_at)
VALUES ('33333333-3333-3333-3333-333333333333', 10, 'AJU-000001', 'COUNT', '44444444-4444-4444-4444-444444444444',
        '16e6b328-d953-4ebc-a277-c301a0ac182d', now());
INSERT INTO public.stock_adjustment_lines (adjustment_id, product_id, expected_stock, counted_stock)
VALUES ('33333333-3333-3333-3333-333333333333', '11111111-1111-1111-1111-111111111111', 5, 4);

-- The cost of the product, already announced: otherwise the service would announce it when starting.
INSERT INTO public.outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                                  payload, status, attempts, next_attempt_at, created_at, updated_at, published_at)
VALUES ('ae483992-3109-33b3-a61f-f319bf244bbd', 'PRODUCT_COST', '11111111-1111-1111-1111-111111111111',
        'catalog.product.cost', 1, 'catalog.product-costs.v1', '10', '{"a": 1}',
        'PUBLISHED', 1, now(), now(), now(), now());
