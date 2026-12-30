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

CREATE TABLE public.purchase_lines (
    purchase_id uuid NOT NULL,
    description character varying(200),
    discount numeric(18,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    product_id uuid,
    product_name character varying(200),
    quantity numeric(18,4) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit_cost numeric(18,2) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_purchase_lines_values CHECK (((quantity > (0)::numeric) AND (unit_cost >= (0)::numeric) AND ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)) AND ((itbis_rate >= (0)::numeric) AND (itbis_rate <= (100)::numeric)))),
    CONSTRAINT purchase_lines_line_index_check CHECK ((line_index >= 0))
);

CREATE TABLE public.purchase_payments (
    id uuid NOT NULL,
    account_id uuid,
    amount numeric(18,2) NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    idempotency_key uuid NOT NULL,
    method character varying(20) NOT NULL,
    notes character varying(500),
    number character varying(20) NOT NULL,
    payment_date date NOT NULL,
    purchase_id uuid NOT NULL,
    reference character varying(50),
    isr_amount numeric(18,2),
    isr_base numeric(18,2),
    isr_concept character varying(30),
    isr_rate numeric(5,2),
    itbis_amount numeric(18,2),
    itbis_base numeric(18,2),
    itbis_concept character varying(30),
    itbis_rate numeric(5,2),
    CONSTRAINT ck_purchase_payments_values CHECK (((company_id > 0) AND (amount > (0)::numeric) AND (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')) AND ((method NOT IN ('TRANSFER', 'CHECK')) OR (reference IS NOT NULL)))),
    CONSTRAINT ck_purchase_payments_withholding CHECK (((num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)) AND (num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)) AND (COALESCE(isr_amount, (0)::numeric) >= (0)::numeric) AND (COALESCE(itbis_amount, (0)::numeric) >= (0)::numeric) AND ((COALESCE(isr_amount, (0)::numeric) + COALESCE(itbis_amount, (0)::numeric)) < amount))),
    CONSTRAINT purchase_payments_isr_concept_check CHECK ((isr_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL', 'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY'))),
    CONSTRAINT purchase_payments_itbis_concept_check CHECK ((itbis_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL', 'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY'))),
    CONSTRAINT purchase_payments_method_check CHECK ((method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')))
);

CREATE TABLE public.purchase_reception_lines (
    reception_id uuid NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_purchase_reception_lines_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT purchase_reception_lines_line_index_check CHECK ((line_index >= 0))
);

CREATE TABLE public.purchase_reception_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT purchase_reception_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.purchase_receptions (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    idempotency_key uuid NOT NULL,
    notes character varying(500),
    number character varying(20) NOT NULL,
    purchase_id uuid NOT NULL,
    reception_date date NOT NULL
);

CREATE TABLE public.purchase_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT purchase_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.purchases (
    id uuid NOT NULL,
    asset_category character varying(30),
    balance numeric(18,2) NOT NULL,
    isr_amount numeric(18,2),
    isr_base numeric(18,2),
    isr_concept character varying(30),
    isr_rate numeric(5,2),
    itbis_amount numeric(18,2),
    itbis_base numeric(18,2),
    itbis_concept character varying(30),
    itbis_rate numeric(5,2),
    company_id bigint NOT NULL,
    concept character varying(200) NOT NULL,
    cost_type character varying(30),
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    credited numeric(18,2),
    debited numeric(18,2),
    discount numeric(18,2) NOT NULL,
    document_date date NOT NULL,
    due_date date,
    expense_amount numeric(18,2),
    expense_category character varying(30),
    expense_concept character varying(200),
    expense_itbis_rate numeric(5,2),
    idempotency_key uuid,
    isr_withheld numeric(18,2),
    itbis numeric(18,2) NOT NULL,
    itbis_withheld numeric(18,2),
    line_count integer NOT NULL,
    ncf character varying(13),
    notes character varying(1000),
    number character varying(20) NOT NULL,
    payment_account_id uuid,
    payment_condition character varying(20) NOT NULL,
    payment_method character varying(20),
    payment_reference character varying(50),
    payment_status character varying(20),
    receipt_type character varying(30) NOT NULL,
    reception_status character varying(20),
    search_text text NOT NULL,
    services_amount numeric(18,2),
    status character varying(20) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    supplier_id uuid NOT NULL,
    supplier_invoice_number character varying(50),
    supplier_name character varying(200) NOT NULL,
    selective_tax numeric(18,2),
    other_taxes numeric(18,2),
    legal_tip numeric(18,2),
    itbis_to_cost numeric(18,2),
    itbis_proportional numeric(18,2),
    total numeric(18,2) NOT NULL,
    type character varying(20) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    warehouse character varying(100),
    CONSTRAINT ck_purchases_amounts CHECK (((subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total >= (0)::numeric) AND (balance >= (0)::numeric) AND (COALESCE(debited, (0)::numeric) >= (0)::numeric) AND ((COALESCE(credited, (0)::numeric) >= (0)::numeric) AND (COALESCE(credited, (0)::numeric) <= (total + COALESCE(debited, (0)::numeric)))) AND (balance <= ((total + COALESCE(debited, (0)::numeric)) - COALESCE(credited, (0)::numeric))))),
    CONSTRAINT ck_purchases_cash_payment CHECK ((((payment_method IS NULL) OR (payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))) AND (((payment_condition)::text = 'CASH'::text) OR ((payment_method IS NULL) AND (payment_account_id IS NULL) AND (payment_reference IS NULL))) AND (((status)::text = 'DRAFT'::text) OR ((payment_method IS NULL) = (payment_account_id IS NULL))))),
    CONSTRAINT ck_purchases_company_id_positive CHECK ((company_id > 0)),
    CONSTRAINT ck_purchases_dgii CHECK (((cost_type IS NOT NULL) AND (services_amount IS NOT NULL) AND (services_amount >= (0)::numeric) AND (services_amount <= (subtotal - discount)) AND (((type)::text <> 'PURCHASE'::text) OR (services_amount = (0)::numeric)))),
    CONSTRAINT ck_purchases_due_date CHECK (((((payment_condition)::text = 'CREDIT'::text) AND (due_date IS NOT NULL) AND (due_date >= document_date)) OR (((payment_condition)::text = 'CASH'::text) AND (due_date IS NULL)))),
    CONSTRAINT ck_purchases_payment_status CHECK (((((status)::text = 'DRAFT'::text) AND (payment_status IS NULL)) OR (((status)::text = 'REGISTERED'::text) AND (payment_status IS NOT NULL)) OR (((status)::text = 'OPENING_BALANCE'::text) AND (payment_status IS NOT NULL) AND ((payment_condition)::text = 'CREDIT'::text)))),
    CONSTRAINT ck_purchases_payment_status_balance CHECK (((payment_status IS NULL) OR (((payment_status)::text = 'PAID'::text) AND (balance = (0)::numeric)) OR (((payment_status)::text = 'PENDING'::text) AND (balance = ((total + COALESCE(debited, (0)::numeric)) - COALESCE(credited, (0)::numeric)))) OR (((payment_status)::text = 'PARTIAL'::text) AND (balance > (0)::numeric) AND (balance < ((total + COALESCE(debited, (0)::numeric)) - COALESCE(credited, (0)::numeric)))))),
    CONSTRAINT ck_purchases_taxes CHECK (((COALESCE(selective_tax, (0)::numeric) >= (0)::numeric) AND (COALESCE(other_taxes, (0)::numeric) >= (0)::numeric) AND (COALESCE(legal_tip, (0)::numeric) >= (0)::numeric) AND (COALESCE(itbis_to_cost, (0)::numeric) >= (0)::numeric) AND (COALESCE(itbis_proportional, (0)::numeric) >= (0)::numeric) AND ((COALESCE(itbis_to_cost, (0)::numeric) + COALESCE(itbis_proportional, (0)::numeric)) <= itbis))),
    CONSTRAINT ck_purchases_withholding CHECK (((num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)) AND (num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)) AND (((isr_concept IS NULL) AND (itbis_concept IS NULL)) OR (((status)::text = 'REGISTERED'::text) AND ((payment_condition)::text = 'CASH'::text))) AND (COALESCE(isr_withheld, (0)::numeric) >= (0)::numeric) AND (COALESCE(itbis_withheld, (0)::numeric) >= (0)::numeric))),
    CONSTRAINT purchases_asset_category_check CHECK ((asset_category IN ('IT_EQUIPMENT', 'FURNITURE', 'MACHINERY', 'VEHICLES', 'OTHER'))),
    CONSTRAINT purchases_cost_type_check CHECK ((cost_type IN ('PERSONNEL', 'WORK_SUPPLIES_SERVICES', 'LEASES', 'FIXED_ASSETS', 'REPRESENTATION', 'OTHER_DEDUCTIONS', 'FINANCIAL', 'EXTRAORDINARY', 'COST_OF_SALES', 'ASSET_ACQUISITION', 'INSURANCE'))),
    CONSTRAINT purchases_expense_category_check CHECK ((expense_category IN ('ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE', 'ADVERTISING', 'PROFESSIONAL_SERVICES', 'OTHER'))),
    CONSTRAINT purchases_isr_concept_check CHECK ((isr_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL', 'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY'))),
    CONSTRAINT purchases_itbis_concept_check CHECK ((itbis_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL', 'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY'))),
    CONSTRAINT purchases_payment_condition_check CHECK ((payment_condition IN ('CASH', 'CREDIT'))),
    CONSTRAINT purchases_payment_method_check CHECK ((payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))),
    CONSTRAINT purchases_payment_status_check CHECK ((payment_status IN ('PAID', 'PENDING', 'PARTIAL'))),
    CONSTRAINT purchases_receipt_type_check CHECK ((receipt_type IN ('CREDITO_FISCAL', 'CONSUMO', 'COMPRAS', 'GASTOS_MENORES', 'OTRO'))),
    CONSTRAINT purchases_reception_status_check CHECK ((reception_status IN ('PENDING', 'COMPLETE', 'PARTIAL'))),
    CONSTRAINT purchases_status_check CHECK ((status IN ('DRAFT', 'REGISTERED', 'OPENING_BALANCE'))),
    CONSTRAINT purchases_type_check CHECK ((type IN ('PURCHASE', 'EXPENSE', 'ASSET')))
);

CREATE TABLE public.received_invoice_lines (
    received_invoice_id uuid NOT NULL,
    description character varying(1000) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit_price numeric(18,2) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT received_invoice_lines_line_index_check CHECK ((line_index >= 0))
);

CREATE TABLE public.received_invoices (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    discount numeric(18,2) NOT NULL,
    due_date date,
    issue_date date NOT NULL,
    issuer_name character varying(200) NOT NULL,
    issuer_tax_id character varying(11) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    ncf character varying(13) NOT NULL,
    next_attempt_at timestamp(6) with time zone,
    payment_condition character varying(20) NOT NULL,
    reason character varying(250),
    received_at timestamp(6) with time zone NOT NULL,
    responded_at timestamp(6) with time zone,
    responded_by uuid,
    responded_by_name character varying(200),
    response_sent_at timestamp(6) with time zone,
    search_text character varying(300) NOT NULL,
    status character varying(20) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    selective_tax numeric(18,2),
    other_taxes numeric(18,2),
    legal_tip numeric(18,2),
    total numeric(18,2) NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_received_invoices_response CHECK (((((status)::text = 'PENDING'::text) = (responded_at IS NULL)) AND (((status)::text = 'REJECTED'::text) = (reason IS NOT NULL)) AND (((status)::text <> 'PENDING'::text) OR ((response_sent_at IS NULL) AND (next_attempt_at IS NULL))))),
    CONSTRAINT ck_received_invoices_values CHECK (((company_id > 0) AND ((ncf)::text ~ '^E31[0-9]{10}$'::text) AND ((issuer_tax_id)::text ~ '^([0-9]{9}|[0-9]{11})$'::text))),
    CONSTRAINT received_invoices_payment_condition_check CHECK ((payment_condition IN ('CASH', 'CREDIT'))),
    CONSTRAINT received_invoices_status_check CHECK ((status IN ('PENDING', 'APPROVED', 'REJECTED')))
);

CREATE TABLE public.supplier_note_lines (
    note_id uuid NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_supplier_note_lines_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT supplier_note_lines_line_index_check CHECK ((line_index >= 0))
);

CREATE TABLE public.supplier_note_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT supplier_note_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.supplier_notes (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    goods_amount numeric(18,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    itbis numeric(18,2) NOT NULL,
    kind character varying(10) NOT NULL,
    ncf character varying(13) NOT NULL,
    note_date date NOT NULL,
    number character varying(20) NOT NULL,
    payment_account_id uuid,
    payment_method character varying(20),
    payment_reference character varying(50),
    purchase_id uuid NOT NULL,
    reason character varying(500) NOT NULL,
    services_amount numeric(18,2) NOT NULL,
    settled numeric(18,2) NOT NULL,
    supplier_id uuid NOT NULL,
    selective_tax numeric(18,2),
    other_taxes numeric(18,2),
    legal_tip numeric(18,2),
    total numeric(18,2) NOT NULL,
    CONSTRAINT ck_supplier_notes_settlement CHECK ((((settled > (0)::numeric) = (payment_method IS NOT NULL)) AND ((settled > (0)::numeric) = (payment_account_id IS NOT NULL)) AND ((payment_method IS NULL) OR (payment_method NOT IN ('TRANSFER', 'CHECK')) OR (payment_reference IS NOT NULL)))),
    CONSTRAINT ck_supplier_notes_values CHECK (((company_id > 0) AND (goods_amount >= (0)::numeric) AND (services_amount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (COALESCE(selective_tax, (0)::numeric) >= (0)::numeric) AND (COALESCE(other_taxes, (0)::numeric) >= (0)::numeric) AND (COALESCE(legal_tip, (0)::numeric) >= (0)::numeric) AND ((goods_amount + services_amount) > (0)::numeric) AND (total = (((((goods_amount + services_amount) + itbis) + COALESCE(selective_tax, (0)::numeric)) + COALESCE(other_taxes, (0)::numeric)) + COALESCE(legal_tip, (0)::numeric))) AND ((settled >= (0)::numeric) AND (settled <= total)) AND ((((kind)::text = 'CREDIT'::text) AND ((ncf)::text ~ '^(B04[0-9]{8}|E34[0-9]{10})$'::text)) OR (((kind)::text = 'DEBIT'::text) AND ((ncf)::text ~ '^(B03[0-9]{8}|E33[0-9]{10})$'::text))))),
    CONSTRAINT supplier_notes_kind_check CHECK ((kind IN ('CREDIT', 'DEBIT'))),
    CONSTRAINT supplier_notes_payment_method_check CHECK ((payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')))
);

CREATE TABLE public.supplier_payment_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT supplier_payment_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.suppliers (
    id uuid NOT NULL,
    address character varying(300),
    category character varying(40),
    company_id bigint NOT NULL,
    contact_name character varying(150),
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    credit_term_days integer,
    email character varying(254),
    name character varying(200) NOT NULL,
    notes character varying(1000),
    payment_term character varying(20) NOT NULL,
    phone character varying(20),
    status character varying(20) NOT NULL,
    supply_type character varying(20) NOT NULL,
    tax_id character varying(11),
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_suppliers_company_id_positive CHECK ((company_id > 0)),
    CONSTRAINT ck_suppliers_credit_term CHECK (((((payment_term)::text = 'CASH'::text) AND (credit_term_days IS NULL)) OR (((payment_term)::text <> 'CASH'::text) AND (credit_term_days IS NOT NULL) AND (credit_term_days IN (15, 30, 60, 90))))),
    CONSTRAINT ck_suppliers_tax_id_digits CHECK (((tax_id IS NULL) OR ((tax_id)::text ~ '^([0-9]{9}|[0-9]{11})$'::text))),
    CONSTRAINT suppliers_category_check CHECK ((category IN ('MATERIALS_AND_SUPPLIES', 'TECHNOLOGY_EQUIPMENT', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER'))),
    CONSTRAINT suppliers_payment_term_check CHECK ((payment_term IN ('CASH', 'CREDIT', 'BOTH'))),
    CONSTRAINT suppliers_status_check CHECK ((status IN ('ACTIVE', 'INACTIVE'))),
    CONSTRAINT suppliers_supply_type_check CHECK ((supply_type IN ('PRODUCTS', 'SERVICES', 'BOTH')))
);

CREATE TABLE public.withholding_rates (
    concept character varying(30) NOT NULL,
    valid_from date NOT NULL,
    rate numeric(5,2) NOT NULL,
    CONSTRAINT withholding_rates_rate_check CHECK (((rate > (0)::numeric) AND (rate <= (100)::numeric)))
);

ALTER TABLE ONLY public.outbox_events
    ADD CONSTRAINT outbox_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.purchase_lines
    ADD CONSTRAINT purchase_lines_pkey PRIMARY KEY (purchase_id, line_index);

ALTER TABLE ONLY public.purchase_payments
    ADD CONSTRAINT purchase_payments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.purchase_reception_lines
    ADD CONSTRAINT purchase_reception_lines_pkey PRIMARY KEY (reception_id, line_index);

ALTER TABLE ONLY public.purchase_reception_sequences
    ADD CONSTRAINT purchase_reception_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.purchase_receptions
    ADD CONSTRAINT purchase_receptions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.purchase_sequences
    ADD CONSTRAINT purchase_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.purchases
    ADD CONSTRAINT purchases_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.received_invoice_lines
    ADD CONSTRAINT received_invoice_lines_pkey PRIMARY KEY (received_invoice_id, line_index);

ALTER TABLE ONLY public.received_invoices
    ADD CONSTRAINT received_invoices_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.supplier_note_lines
    ADD CONSTRAINT supplier_note_lines_pkey PRIMARY KEY (note_id, line_index);

ALTER TABLE ONLY public.supplier_note_sequences
    ADD CONSTRAINT supplier_note_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.supplier_notes
    ADD CONSTRAINT supplier_notes_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.supplier_payment_sequences
    ADD CONSTRAINT supplier_payment_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.suppliers
    ADD CONSTRAINT suppliers_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.withholding_rates
    ADD CONSTRAINT withholding_rates_pkey PRIMARY KEY (concept, valid_from);

CREATE INDEX idx_outbox_pending_events ON public.outbox_events USING btree (next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text);

CREATE INDEX idx_outbox_processing_lease ON public.outbox_events USING btree (locked_until) WHERE ((status)::text = 'PROCESSING'::text);

CREATE INDEX ix_purchase_payments_date ON public.purchase_payments USING btree (company_id, payment_date);

CREATE INDEX ix_purchase_payments_purchase ON public.purchase_payments USING btree (company_id, purchase_id, payment_date);

CREATE INDEX ix_purchase_receptions_purchase ON public.purchase_receptions USING btree (company_id, purchase_id, number);

CREATE INDEX ix_purchases_company_document_date ON public.purchases USING btree (company_id, document_date DESC, number DESC);

CREATE INDEX ix_purchases_company_open_accounts ON public.purchases USING btree (company_id, due_date, number) WHERE ((status IN ('REGISTERED', 'OPENING_BALANCE')) AND ((payment_condition)::text = 'CREDIT'::text));

CREATE INDEX ix_purchases_company_supplier_ncf ON public.purchases USING btree (company_id, supplier_id, ncf) WHERE (ncf IS NOT NULL);

CREATE INDEX ix_received_invoices_company_received ON public.received_invoices USING btree (company_id, received_at DESC);

CREATE INDEX ix_received_invoices_due ON public.received_invoices USING btree (next_attempt_at) WHERE (next_attempt_at IS NOT NULL);

CREATE INDEX ix_supplier_notes_purchase ON public.supplier_notes USING btree (company_id, purchase_id, number);

CREATE INDEX ix_suppliers_company_name ON public.suppliers USING btree (company_id, lower((name)::text));

CREATE UNIQUE INDEX uk_purchase_payments_company_idempotency_key ON public.purchase_payments USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_purchase_payments_company_number ON public.purchase_payments USING btree (company_id, number);

CREATE UNIQUE INDEX uk_purchase_receptions_company_idempotency_key ON public.purchase_receptions USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_purchase_receptions_company_number ON public.purchase_receptions USING btree (company_id, number);

CREATE UNIQUE INDEX uk_purchases_company_idempotency_key ON public.purchases USING btree (company_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);

CREATE UNIQUE INDEX uk_purchases_company_own_number ON public.purchases USING btree (company_id, number) WHERE ((status)::text <> 'OPENING_BALANCE'::text);

CREATE UNIQUE INDEX uk_purchases_opening_supplier_number ON public.purchases USING btree (company_id, supplier_id, lower((number)::text)) WHERE ((status)::text = 'OPENING_BALANCE'::text);

CREATE UNIQUE INDEX uk_received_invoices_company_issuer_ncf ON public.received_invoices USING btree (company_id, issuer_tax_id, ncf);

CREATE UNIQUE INDEX uk_supplier_notes_company_idempotency_key ON public.supplier_notes USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_supplier_notes_company_number ON public.supplier_notes USING btree (company_id, number);

CREATE UNIQUE INDEX uk_supplier_notes_supplier_ncf ON public.supplier_notes USING btree (company_id, supplier_id, ncf);

CREATE UNIQUE INDEX uk_suppliers_company_tax_id ON public.suppliers USING btree (company_id, tax_id) WHERE (tax_id IS NOT NULL);

ALTER TABLE ONLY public.purchase_reception_lines
    ADD CONSTRAINT fk62a63hn9iovqwa1544teupt1v FOREIGN KEY (reception_id) REFERENCES public.purchase_receptions(id);

ALTER TABLE ONLY public.purchase_lines
    ADD CONSTRAINT fk6g7pnc6oq338s465fh8ym425w FOREIGN KEY (purchase_id) REFERENCES public.purchases(id);

ALTER TABLE ONLY public.supplier_note_lines
    ADD CONSTRAINT fk7q47mihqoi5cb1k590wr3nncg FOREIGN KEY (note_id) REFERENCES public.supplier_notes(id);

ALTER TABLE ONLY public.purchase_payments
    ADD CONSTRAINT fk_purchase_payments_purchase FOREIGN KEY (purchase_id) REFERENCES public.purchases(id);

ALTER TABLE ONLY public.purchase_receptions
    ADD CONSTRAINT fk_purchase_receptions_purchase FOREIGN KEY (purchase_id) REFERENCES public.purchases(id);

ALTER TABLE ONLY public.supplier_notes
    ADD CONSTRAINT fk_supplier_notes_purchase FOREIGN KEY (purchase_id) REFERENCES public.purchases(id);

ALTER TABLE ONLY public.received_invoice_lines
    ADD CONSTRAINT fkaxg609ydyefpmvmedshjg5q59 FOREIGN KEY (received_invoice_id) REFERENCES public.received_invoices(id);

INSERT INTO public.suppliers (id, company_id, name, tax_id, payment_term, credit_term_days, supply_type, status,
                              created_by, created_at, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'Suministros', '131000001', 'CREDIT', 30, 'PRODUCTS', 'ACTIVE',
        '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 0);

-- 1000 + 180 of ITBIS; 118 credited and 500 paid.
INSERT INTO public.purchase_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.purchases (id, company_id, number, type, status, supplier_id, supplier_name, receipt_type, ncf,
                              document_date, due_date, payment_condition, payment_status, reception_status, cost_type,
                              services_amount, subtotal, discount, itbis, total, credited, balance, concept, line_count,
                              search_text, idempotency_key, created_by, created_at, updated_at, version)
VALUES ('22222222-2222-2222-2222-222222222222', 10, 'CMP-000001', 'PURCHASE', 'REGISTERED',
        '11111111-1111-1111-1111-111111111111', 'Suministros', 'CREDITO_FISCAL', 'B0100000001', '2026-12-01', '2026-12-31',
        'CREDIT', 'PARTIAL', 'PARTIAL', 'COST_OF_SALES', 0, 1000, 0, 180, 1180, 118, 562, 'Tinta', 1, 'tinta',
        '33333333-3333-3333-3333-333333333333', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 2);
INSERT INTO public.purchase_lines (purchase_id, line_index, product_id, product_name, quantity, unit_cost,
                                   discount_percent, discount, itbis_rate, itbis, subtotal, total)
VALUES ('22222222-2222-2222-2222-222222222222', 0, '44444444-4444-4444-4444-444444444444', 'Tinta', 10, 100, 0, 0, 18, 180, 1000,
        1180);

INSERT INTO public.purchase_reception_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.purchase_receptions (id, company_id, number, purchase_id, reception_date, idempotency_key, created_by,
                                        created_by_name, created_at)
VALUES ('55555555-5555-5555-5555-555555555555', 10, 'RCP-000001', '22222222-2222-2222-2222-222222222222', '2026-12-02',
        '55555555-5555-5555-5555-555555555555', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());
INSERT INTO public.purchase_reception_lines (reception_id, line_index, product_id, product_name, quantity)
VALUES ('55555555-5555-5555-5555-555555555555', 0, '44444444-4444-4444-4444-444444444444', 'Tinta', 4);

INSERT INTO public.supplier_payment_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.purchase_payments (id, company_id, number, purchase_id, amount, method, payment_date, idempotency_key,
                                      created_by, created_by_name, created_at)
VALUES ('66666666-6666-6666-6666-666666666666', 10, 'PAG-000001', '22222222-2222-2222-2222-222222222222', 500, 'CASH', '2026-12-03',
        '66666666-6666-6666-6666-666666666666', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());

INSERT INTO public.supplier_note_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.supplier_notes (id, company_id, number, kind, ncf, note_date, purchase_id, supplier_id, reason,
                                   goods_amount, services_amount, itbis, total, settled, idempotency_key, created_by,
                                   created_by_name, created_at)
VALUES ('77777777-7777-7777-7777-777777777777', 10, 'NPR-000001', 'CREDIT', 'B0400000001', '2026-12-04',
        '22222222-2222-2222-2222-222222222222', '11111111-1111-1111-1111-111111111111', 'Devolucion', 100, 0, 18, 118, 0,
        '77777777-7777-7777-7777-777777777777', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());
INSERT INTO public.supplier_note_lines (note_id, line_index, product_id, product_name, quantity)
VALUES ('77777777-7777-7777-7777-777777777777', 0, '44444444-4444-4444-4444-444444444444', 'Tinta', 1);

INSERT INTO public.received_invoices (id, company_id, issuer_name, issuer_tax_id, ncf, issue_date, payment_condition,
                                      subtotal, discount, itbis, total, status, search_text, received_at, version)
VALUES ('88888888-8888-8888-8888-888888888888', 10, 'Suministros', '131000001', 'E310000000001', '2026-12-05', 'CASH',
        100, 0, 18, 118, 'PENDING', 'suministros', now(), 0);
INSERT INTO public.received_invoice_lines (received_invoice_id, line_index, description, quantity, unit_price,
                                           discount_percent, itbis_rate, total)
VALUES ('88888888-8888-8888-8888-888888888888', 0, 'Tinta', 1, 100, 0, 18, 118);

-- A rate corrected by hand: the upgrade must not restore the original one.
INSERT INTO public.withholding_rates (concept, valid_from, rate)
VALUES ('ISR_RENT', '2012-01-01', 10), ('ISR_RENT', '2026-07-01', 12);

-- The payment, already announced: otherwise the service would announce it when starting (SupplierPaymentBackfill).
INSERT INTO public.outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                                  payload, status, attempts, next_attempt_at, created_at, updated_at, published_at)
VALUES ('99999999-9999-9999-9999-999999999999', 'SUPPLIER_PAYMENT', '66666666-6666-6666-6666-666666666666',
        'purchasing.supplier-payment.registered', 1, 'purchasing.supplier-payments.v1', '10', '{"a": 1}',
        'PUBLISHED', 1, now(), now(), now(), now());
