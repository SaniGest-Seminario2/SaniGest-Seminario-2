-- pg_dump of a database created by the last version without Flyway, plus two rows. Frozen: it is what
-- SchemaMigrationTest upgrades. The enum CHECKs are written with IN, as Hibernate created them: PostgreSQL stores
-- the text of a dump loaded again in a different form.
CREATE TABLE public.customers (
    id uuid NOT NULL,
    address character varying(300),
    category character varying(20) NOT NULL,
    company_id bigint NOT NULL,
    country character varying(100) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    customer_type character varying(20) NOT NULL,
    email character varying(254),
    fiscal_receipt_type character varying(20) NOT NULL,
    full_name character varying(200) NOT NULL,
    municipality character varying(100),
    notes character varying(1000),
    payment_term character varying(20) NOT NULL,
    primary_phone character varying(20),
    province character varying(100),
    secondary_phone character varying(20),
    status character varying(20) NOT NULL,
    tax_id character varying(11),
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_customers_company_id_positive CHECK ((company_id > 0)),
    CONSTRAINT ck_customers_tax_id_digits CHECK (((tax_id IS NULL) OR ((tax_id)::text ~ '^([0-9]{9}|[0-9]{11})$'::text))),
    CONSTRAINT customers_category_check CHECK (category IN ('REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE')),
    CONSTRAINT customers_customer_type_check CHECK (customer_type IN ('INDIVIDUAL', 'LEGAL_ENTITY')),
    CONSTRAINT customers_fiscal_receipt_type_check CHECK (fiscal_receipt_type IN ('FINAL_CONSUMER', 'TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL')),
    CONSTRAINT customers_payment_term_check CHECK (payment_term IN ('CASH', 'CREDIT', 'BOTH')),
    CONSTRAINT customers_status_check CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_pkey PRIMARY KEY (id);

CREATE INDEX ix_customers_company_name ON public.customers USING btree (company_id, lower((full_name)::text));

CREATE UNIQUE INDEX uk_customers_company_tax_id ON public.customers USING btree (company_id, tax_id) WHERE (tax_id IS NOT NULL);

INSERT INTO public.customers (id, company_id, customer_type, full_name, tax_id, country, fiscal_receipt_type,
                              payment_term, category, status, created_by, created_at, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'LEGAL_ENTITY', 'Hotel Prueba SRL', '101000001', 'República Dominicana',
        'TAX_CREDIT', 'CREDIT', 'CORPORATE', 'ACTIVE', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 3),
       ('22222222-2222-2222-2222-222222222222', 10, 'INDIVIDUAL', 'Ana Prueba', NULL, 'República Dominicana',
        'FINAL_CONSUMER', 'CASH', 'REGULAR', 'INACTIVE', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 0);
