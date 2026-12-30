-- pg_dump of a database created by the last version without Flyway, plus some rows. Frozen: it is what
-- SchemaMigrationTest upgrades. The value lists are written with IN, as they were created: PostgreSQL stores the
-- text of a dump loaded again in a different form.
CREATE TABLE public.bank_statement_lines (
    id uuid NOT NULL,
    account_id uuid NOT NULL,
    amount numeric(18,2) NOT NULL,
    company_id bigint NOT NULL,
    line_date date NOT NULL,
    description character varying(200) NOT NULL,
    imported_at timestamp(6) with time zone NOT NULL,
    imported_by uuid NOT NULL,
    occurrence integer NOT NULL,
    reconciled_at timestamp(6) with time zone,
    reconciled_by_name character varying(200),
    reference character varying(50) NOT NULL,
    CONSTRAINT ck_bank_statement_lines_values CHECK (((company_id > 0) AND (amount <> (0)::numeric) AND (occurrence > 0) AND ((reconciled_at IS NULL) = (reconciled_by_name IS NULL))))
);

CREATE TABLE public.cash_collection_tenders (
    collection_id uuid NOT NULL,
    amount numeric(18,2) NOT NULL,
    method character varying(20) NOT NULL,
    payment_id uuid,
    reference character varying(50),
    "position" integer NOT NULL,
    CONSTRAINT cash_collection_tenders_method_check CHECK ((method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))),
    CONSTRAINT cash_collection_tenders_position_check CHECK (("position" >= 0)),
    CONSTRAINT ck_cash_collection_tenders_values CHECK (((amount > (0)::numeric) AND (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')) AND ((method NOT IN ('TRANSFER', 'CHECK')) OR (reference IS NOT NULL))))
);

CREATE TABLE public.cash_collections (
    id uuid NOT NULL,
    applied numeric(18,2) NOT NULL,
    change_given numeric(18,2) NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    customer_name character varying(200) NOT NULL,
    idempotency_key uuid NOT NULL,
    invoice_id uuid NOT NULL,
    invoice_number character varying(20) NOT NULL,
    notes character varying(500),
    number character varying(20) NOT NULL,
    received numeric(18,2) NOT NULL,
    session_id uuid NOT NULL,
    CONSTRAINT ck_cash_collections_values CHECK (((applied > (0)::numeric) AND (received >= applied) AND (change_given >= (0)::numeric)))
);

CREATE TABLE public.cash_sequences (
    company_id bigint NOT NULL,
    kind character varying(20) NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT cash_sequences_kind_check CHECK ((kind IN ('SESSION', 'COLLECTION'))),
    CONSTRAINT cash_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.cash_sessions (
    id uuid NOT NULL,
    cash_change numeric(18,2) NOT NULL,
    cash_received numeric(18,2) NOT NULL,
    cash_refunds numeric(18,2),
    cash_sales numeric(18,2),
    cashier_id uuid NOT NULL,
    cashier_name character varying(200) NOT NULL,
    close_idempotency_key uuid,
    closed_at timestamp(6) with time zone,
    closed_by uuid,
    closed_by_name character varying(200),
    collected numeric(18,2) NOT NULL,
    collections_count integer NOT NULL,
    company_id bigint NOT NULL,
    counted_cash numeric(18,2),
    difference numeric(18,2),
    expires_at timestamp(6) with time zone,
    notes character varying(500),
    number character varying(20) NOT NULL,
    open_idempotency_key uuid NOT NULL,
    opened_at timestamp(6) with time zone NOT NULL,
    opening_float numeric(18,2) NOT NULL,
    other_methods numeric(18,2) NOT NULL,
    status character varying(10) NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT cash_sessions_status_check CHECK ((status IN ('OPEN', 'CLOSED'))),
    CONSTRAINT ck_cash_sessions_values CHECK (((company_id > 0) AND (opening_float >= (0)::numeric) AND ((expires_at IS NULL) OR (expires_at > opened_at)) AND (status IN ('OPEN', 'CLOSED')) AND (((status)::text = 'OPEN'::text) OR ((counted_cash IS NOT NULL) AND (difference IS NOT NULL) AND (closed_at IS NOT NULL)))))
);

CREATE TABLE public.collection_reminders (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    invoice_id uuid NOT NULL,
    sent_by uuid,
    sent_on date NOT NULL
);

CREATE TABLE public.credit_note_lines (
    credit_note_id uuid NOT NULL,
    discount numeric(18,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_exempt boolean NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    product_type character varying(20) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit character varying(20),
    unit_price numeric(18,2) NOT NULL,
    invoice_line integer NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_credit_note_lines_values CHECK (((invoice_line >= 0) AND (quantity > (0)::numeric) AND (subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total >= (0)::numeric))),
    CONSTRAINT credit_note_lines_line_index_check CHECK ((line_index >= 0)),
    CONSTRAINT credit_note_lines_product_type_check CHECK ((product_type IN ('PRODUCT', 'SERVICE')))
);

CREATE TABLE public.credit_note_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT credit_note_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.credit_notes (
    id uuid NOT NULL,
    cash_session_id uuid,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    customer_id uuid NOT NULL,
    customer_name character varying(200) NOT NULL,
    customer_tax_id character varying(11),
    discount numeric(18,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    income_type character varying(20),
    invoice_id uuid NOT NULL,
    invoice_ncf character varying(13) NOT NULL,
    invoice_number character varying(20) NOT NULL,
    issue_date date NOT NULL,
    issuer_legal_name character varying(255),
    issuer_address character varying(500),
    issuer_municipality character varying(150),
    issuer_province character varying(150),
    issuer_email character varying(254),
    issuer_name character varying(255) NOT NULL,
    issuer_tax_id character varying(11) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_excluded boolean,
    ncf character varying(13) NOT NULL,
    number character varying(20) NOT NULL,
    reason character varying(500) NOT NULL,
    refund_account_id uuid,
    refund_method character varying(20),
    refund_reference character varying(50),
    refunded numeric(18,2) NOT NULL,
    restocked boolean NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    selective_tax numeric(18,2),
    other_taxes numeric(18,2),
    legal_tip numeric(18,2),
    total numeric(18,2) NOT NULL,
    CONSTRAINT ck_credit_notes_refund CHECK ((((refunded > (0)::numeric) = (refund_method IS NOT NULL)) AND ((refunded > (0)::numeric) = (refund_account_id IS NOT NULL)) AND ((refund_method IS NULL) OR (refund_method NOT IN ('TRANSFER', 'CHECK')) OR (refund_reference IS NOT NULL)))),
    CONSTRAINT ck_credit_notes_taxes CHECK (((COALESCE(selective_tax, (0)::numeric) >= (0)::numeric) AND (COALESCE(other_taxes, (0)::numeric) >= (0)::numeric) AND (COALESCE(legal_tip, (0)::numeric) >= (0)::numeric))),
    CONSTRAINT ck_credit_notes_values CHECK (((company_id > 0) AND (subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total > (0)::numeric) AND ((refunded >= (0)::numeric) AND (refunded <= total)) AND ((ncf)::text ~ '^(B04[0-9]{8}|E34[0-9]{10})$'::text))),
    CONSTRAINT credit_notes_income_type_check CHECK ((income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER'))),
    CONSTRAINT credit_notes_refund_method_check CHECK ((refund_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')))
);

CREATE TABLE public.electronic_invoices (
    invoice_id uuid NOT NULL,
    attempts integer NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    document_type character varying(20),
    issuer_tax_id character varying(11) NOT NULL,
    mail_company_email character varying(254),
    mail_company_name character varying(255),
    mail_footer text,
    mail_to character varying(254),
    message character varying(500),
    next_attempt_at timestamp(6) with time zone,
    qr_url character varying(1000),
    rejected_ncfs text,
    security_code character varying(20),
    signed_at timestamp(6) with time zone,
    simulated boolean NOT NULL,
    status character varying(30) NOT NULL,
    track_id character varying(100),
    invoice_ref uuid GENERATED ALWAYS AS (
CASE
    WHEN ((document_type)::text = 'CREDIT_NOTE'::text) THEN NULL::uuid
    ELSE invoice_id
END) STORED,
    credit_note_ref uuid GENERATED ALWAYS AS (
CASE
    WHEN ((document_type)::text = 'CREDIT_NOTE'::text) THEN invoice_id
    ELSE NULL::uuid
END) STORED,
    CONSTRAINT electronic_invoices_document_type_check CHECK ((document_type IN ('INVOICE', 'CREDIT_NOTE'))),
    CONSTRAINT electronic_invoices_status_check CHECK ((status IN ('PENDING', 'IN_PROCESS', 'ACCEPTED', 'ACCEPTED_CONDITIONAL', 'REJECTED')))
);

CREATE TABLE public.electronic_simulations (
    company_id bigint NOT NULL,
    result character varying(30) NOT NULL,
    CONSTRAINT electronic_simulations_company_id_check CHECK ((company_id > 0))
);

CREATE TABLE public.invoice_lines (
    invoice_id uuid NOT NULL,
    discount numeric(18,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_exempt boolean NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    product_type character varying(20) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit character varying(20),
    unit_price numeric(18,2) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_invoice_lines_values CHECK (((quantity > (0)::numeric) AND (unit_price >= (0)::numeric) AND ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)) AND ((itbis_rate >= (0)::numeric) AND (itbis_rate <= (100)::numeric)) AND ((NOT itbis_exempt) OR (itbis_rate = (0)::numeric)))),
    CONSTRAINT invoice_lines_line_index_check CHECK ((line_index >= 0)),
    CONSTRAINT invoice_lines_product_type_check CHECK ((product_type IN ('PRODUCT', 'SERVICE')))
);

CREATE TABLE public.invoice_payments (
    id uuid NOT NULL,
    account_id uuid,
    amount numeric(18,2) NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    idempotency_key uuid NOT NULL,
    invoice_id uuid NOT NULL,
    isr_withheld numeric(18,2),
    itbis_withheld numeric(18,2),
    method character varying(20),
    notes character varying(500),
    number character varying(20) NOT NULL,
    payment_date date NOT NULL,
    reference character varying(50),
    CONSTRAINT ck_invoice_payments_values CHECK (((company_id > 0) AND (amount > (0)::numeric) AND (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')) AND ((method NOT IN ('TRANSFER', 'CHECK')) OR (reference IS NOT NULL)))),
    CONSTRAINT ck_invoice_payments_withheld CHECK (((COALESCE(isr_withheld, (0)::numeric) >= (0)::numeric) AND (COALESCE(itbis_withheld, (0)::numeric) >= (0)::numeric) AND ((COALESCE(isr_withheld, (0)::numeric) + COALESCE(itbis_withheld, (0)::numeric)) <= amount) AND (((COALESCE(isr_withheld, (0)::numeric) + COALESCE(itbis_withheld, (0)::numeric)) = amount) = (method IS NULL)) AND ((method IS NOT NULL) OR (account_id IS NULL)))),
    CONSTRAINT invoice_payments_method_check CHECK ((method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')))
);

CREATE TABLE public.invoice_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT invoice_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.invoice_usage (
    company_id bigint NOT NULL,
    month date NOT NULL,
    issued integer NOT NULL,
    CONSTRAINT invoice_usage_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT invoice_usage_issued_check CHECK ((issued > 0))
);

CREATE TABLE public.invoices (
    id uuid NOT NULL,
    balance numeric(18,2) NOT NULL,
    cash_session_id uuid,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    credited numeric(18,2),
    customer_id uuid NOT NULL,
    customer_name character varying(200) NOT NULL,
    customer_tax_id character varying(11),
    discount numeric(18,2) NOT NULL,
    due_date date,
    idempotency_key uuid,
    income_type character varying(20),
    isr_withheld numeric(18,2),
    issue_date date NOT NULL,
    issuer_legal_name character varying(255),
    issuer_address character varying(500),
    issuer_municipality character varying(150),
    issuer_province character varying(150),
    issuer_email character varying(254),
    issuer_name character varying(255),
    issuer_tax_id character varying(11),
    itbis numeric(18,2) NOT NULL,
    itbis_withheld numeric(18,2),
    ncf character varying(13),
    ncf_expires_on date,
    notes character varying(1000),
    number character varying(20) NOT NULL,
    payment_account_id uuid,
    payment_condition character varying(20) NOT NULL,
    payment_method character varying(20),
    payment_reference character varying(50),
    payment_status character varying(20),
    quote_id uuid,
    quote_number character varying(30),
    receipt_type character varying(30) NOT NULL,
    recurring_invoice_id uuid,
    search_text text NOT NULL,
    status character varying(20) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    selective_tax numeric(18,2),
    other_taxes numeric(18,2),
    legal_tip numeric(18,2),
    total numeric(18,2) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_invoices_amounts CHECK (((subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total >= (0)::numeric) AND (balance >= (0)::numeric) AND ((COALESCE(credited, (0)::numeric) >= (0)::numeric) AND (COALESCE(credited, (0)::numeric) <= total)) AND (balance <= (total - COALESCE(credited, (0)::numeric))))),
    CONSTRAINT ck_invoices_cash_payment CHECK ((((payment_method IS NULL) OR (payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))) AND (((payment_condition)::text = 'CASH'::text) OR ((payment_method IS NULL) AND (payment_account_id IS NULL) AND (payment_reference IS NULL))) AND (((status)::text = 'DRAFT'::text) OR ((payment_method IS NULL) = (payment_account_id IS NULL))))),
    CONSTRAINT ck_invoices_company_id_positive CHECK ((company_id > 0)),
    CONSTRAINT ck_invoices_due_date CHECK (((((payment_condition)::text = 'CREDIT'::text) AND (due_date IS NOT NULL) AND (due_date >= issue_date)) OR (((payment_condition)::text = 'CASH'::text) AND (due_date IS NULL)))),
    CONSTRAINT ck_invoices_issued_fields CHECK (((((status)::text = 'DRAFT'::text) AND (ncf IS NULL) AND (payment_status IS NULL)) OR (((status)::text = 'ISSUED'::text) AND (ncf IS NOT NULL) AND (payment_status IS NOT NULL)) OR (((status)::text = 'OPENING_BALANCE'::text) AND (ncf IS NULL) AND (payment_status IS NOT NULL) AND ((payment_condition)::text = 'CREDIT'::text)))),
    CONSTRAINT ck_invoices_ncf_series CHECK (((ncf IS NULL) OR (((receipt_type)::text = 'CREDITO_FISCAL'::text) AND ((ncf)::text ~ '^(B01[0-9]{8}|E31[0-9]{10})$'::text)) OR (((receipt_type)::text = 'CONSUMIDOR_FINAL'::text) AND ((ncf)::text ~ '^(B02[0-9]{8}|E32[0-9]{10})$'::text)) OR (((receipt_type)::text = 'REGIMEN_ESPECIAL'::text) AND ((ncf)::text ~ '^(B14[0-9]{8}|E44[0-9]{10})$'::text)) OR (((receipt_type)::text = 'GUBERNAMENTAL'::text) AND ((ncf)::text ~ '^(B15[0-9]{8}|E45[0-9]{10})$'::text)))),
    CONSTRAINT ck_invoices_payment_status_balance CHECK (((payment_status IS NULL) OR (((payment_status)::text = 'PAID'::text) AND (balance = (0)::numeric)) OR (((payment_status)::text = 'PENDING'::text) AND (balance = (total - COALESCE(credited, (0)::numeric)))) OR (((payment_status)::text = 'PARTIAL'::text) AND (balance > (0)::numeric) AND (balance < (total - COALESCE(credited, (0)::numeric)))))),
    CONSTRAINT ck_invoices_tax_credit_customer CHECK (((((receipt_type)::text = 'CONSUMIDOR_FINAL'::text) OR (customer_tax_id IS NOT NULL)) AND (((receipt_type)::text <> 'REGIMEN_ESPECIAL'::text) OR (itbis = (0)::numeric)))),
    CONSTRAINT ck_invoices_taxes CHECK (((COALESCE(selective_tax, (0)::numeric) >= (0)::numeric) AND (COALESCE(other_taxes, (0)::numeric) >= (0)::numeric) AND (COALESCE(legal_tip, (0)::numeric) >= (0)::numeric))),
    CONSTRAINT invoices_income_type_check CHECK ((income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER'))),
    CONSTRAINT invoices_payment_condition_check CHECK ((payment_condition IN ('CASH', 'CREDIT'))),
    CONSTRAINT invoices_payment_method_check CHECK ((payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))),
    CONSTRAINT invoices_payment_status_check CHECK ((payment_status IN ('PAID', 'PENDING', 'PARTIAL'))),
    CONSTRAINT invoices_receipt_type_check CHECK ((receipt_type IN ('CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL'))),
    CONSTRAINT invoices_status_check CHECK ((status IN ('DRAFT', 'ISSUED', 'OPENING_BALANCE')))
);

CREATE TABLE public.it1_drafts (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    import_itbis numeric(18,2) NOT NULL,
    import_itbis_proportional numeric(18,2) NOT NULL,
    adjustment_count integer NOT NULL,
    adjustment_amount numeric(18,2) NOT NULL,
    card_withheld numeric(18,2) NOT NULL,
    state_withheld numeric(18,2) NOT NULL,
    compensable numeric(18,2) NOT NULL,
    previous_credit numeric(18,2) NOT NULL,
    payments_on_account numeric(18,2) NOT NULL,
    compensations numeric(18,2) NOT NULL,
    withholding_payments_on_account numeric(18,2) NOT NULL,
    new_credit numeric(18,2) NOT NULL,
    month character varying(7) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    updated_by uuid NOT NULL
);

CREATE TABLE public.manual_movements (
    id uuid NOT NULL,
    account_id uuid NOT NULL,
    amount numeric(18,2) NOT NULL,
    category character varying(100),
    company_id bigint NOT NULL,
    concept character varying(200) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(200) NOT NULL,
    movement_date date NOT NULL,
    destination_account_id uuid,
    idempotency_key uuid NOT NULL,
    method character varying(20),
    notes character varying(500),
    number character varying(20) NOT NULL,
    party character varying(200),
    reference character varying(50),
    type character varying(20) NOT NULL,
    void_reason character varying(500),
    voided_at timestamp(6) with time zone,
    voided_by uuid,
    voided_by_name character varying(200),
    CONSTRAINT ck_manual_movements_type CHECK (((((type)::text = 'INTERNAL_TRANSFER'::text) AND (destination_account_id IS NOT NULL) AND (destination_account_id <> account_id) AND (category IS NULL) AND (method IS NULL) AND (party IS NULL)) OR ((type IN ('INCOME', 'EXPENSE')) AND (destination_account_id IS NULL) AND (category IS NOT NULL) AND (method IS NOT NULL)))),
    CONSTRAINT ck_manual_movements_values CHECK (((company_id > 0) AND (amount > (0)::numeric) AND ((method IS NULL) OR (method NOT IN ('TRANSFER', 'CHECK')) OR (reference IS NOT NULL)))),
    CONSTRAINT ck_manual_movements_voided CHECK ((num_nulls(voided_at, voided_by, voided_by_name, void_reason) IN (0, 4))),
    CONSTRAINT manual_movements_method_check CHECK ((method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))),
    CONSTRAINT manual_movements_type_check CHECK ((type IN ('INCOME', 'EXPENSE', 'INTERNAL_TRANSFER')))
);

CREATE TABLE public.money_accounts (
    id uuid NOT NULL,
    active boolean NOT NULL,
    code character varying(30),
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    name character varying(60) NOT NULL,
    starting_balance numeric(18,2),
    starting_date date,
    type character varying(20) NOT NULL,
    CONSTRAINT ck_money_accounts_starting_balance CHECK ((((starting_balance IS NULL) = (starting_date IS NULL)) AND ((starting_balance IS NULL) OR (starting_balance >= (0)::numeric)))),
    CONSTRAINT money_accounts_type_check CHECK ((type IN ('CASH', 'BANK', 'CARD')))
);

CREATE TABLE public.movement_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT movement_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.movement_supports (
    movement_id uuid NOT NULL,
    company_id bigint NOT NULL,
    content bytea NOT NULL,
    content_type character varying(50) NOT NULL,
    file_name character varying(150) NOT NULL,
    size integer NOT NULL,
    uploaded_at timestamp(6) with time zone NOT NULL,
    uploaded_by uuid NOT NULL,
    uploaded_by_name character varying(200) NOT NULL,
    CONSTRAINT ck_movement_supports_values CHECK (((company_id > 0) AND ((size >= 1) AND (size <= 5242880)) AND (content_type IN ('application/pdf', 'image/png', 'image/jpeg'))))
);

CREATE TABLE public.ncf_sequences (
    company_id bigint NOT NULL,
    series character varying(3) NOT NULL,
    last_value bigint NOT NULL,
    range_end bigint,
    expires_on date,
    CONSTRAINT ncf_sequences_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT ncf_sequences_last_value_check CHECK ((last_value >= 0)),
    CONSTRAINT ncf_sequences_range_end_check CHECK (((range_end IS NULL) OR ((range_end >= 1) AND (range_end <= '9999999999'::bigint)))),
    CONSTRAINT ncf_sequences_series_check CHECK ((series IN ('B01', 'B02', 'B04', 'B14', 'B15', 'E31', 'E32', 'E34', 'E44', 'E45')))
);

CREATE TABLE public.ncf_voids (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_by_name character varying(255) NOT NULL,
    from_number bigint NOT NULL,
    issuer_tax_id character varying(11),
    message character varying(500),
    next_attempt_at timestamp(6) with time zone,
    reason character varying(500) NOT NULL,
    series character varying(3) NOT NULL,
    status character varying(30),
    to_number bigint NOT NULL,
    void_type character varying(30),
    version bigint NOT NULL,
    CONSTRAINT ck_ncf_voids_values CHECK (((from_number >= 1) AND (to_number >= from_number) AND ((status IS NULL) = (issuer_tax_id IS NULL)))),
    CONSTRAINT ncf_voids_status_check CHECK ((status IN ('PENDING', 'IN_PROCESS', 'ACCEPTED', 'ACCEPTED_CONDITIONAL', 'REJECTED'))),
    CONSTRAINT ncf_voids_void_type_check CHECK ((void_type IN ('DAMAGED_PREPRINTED', 'PREPRINTING_ERROR', 'DEFECTIVE_PRINTING', 'SEQUENCE_ERROR', 'CLOSED_BUSINESS', 'LOST_OR_STOLEN')))
);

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

CREATE TABLE public.payment_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT payment_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.quote_lines (
    quote_id uuid NOT NULL,
    discount numeric(18,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_exempt boolean NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    product_type character varying(20) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit character varying(20),
    unit_price numeric(18,2) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_quote_lines_values CHECK (((quantity > (0)::numeric) AND (unit_price >= (0)::numeric) AND ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)) AND ((itbis_rate >= (0)::numeric) AND (itbis_rate <= (100)::numeric)) AND ((NOT itbis_exempt) OR (itbis_rate = (0)::numeric)))),
    CONSTRAINT quote_lines_line_index_check CHECK ((line_index >= 0)),
    CONSTRAINT quote_lines_product_type_check CHECK ((product_type IN ('PRODUCT', 'SERVICE')))
);

CREATE TABLE public.quote_sequences (
    company_id bigint NOT NULL,
    last_value bigint NOT NULL,
    CONSTRAINT quote_sequences_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT quote_sequences_last_value_check CHECK ((last_value > 0))
);

CREATE TABLE public.quotes (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    customer_id uuid NOT NULL,
    customer_name character varying(200) NOT NULL,
    customer_tax_id character varying(11),
    discount numeric(18,2) NOT NULL,
    idempotency_key uuid NOT NULL,
    invoice_id uuid,
    invoice_number character varying(20),
    issue_date date NOT NULL,
    itbis numeric(18,2) NOT NULL,
    notes character varying(1000),
    number character varying(30) NOT NULL,
    search_text text NOT NULL,
    status character varying(20) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    valid_until date NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_quotes_invoiced CHECK (((status IN ('OPEN', 'REJECTED', 'INVOICED')) AND (((status)::text = 'INVOICED'::text) = (invoice_id IS NOT NULL)) AND ((invoice_id IS NULL) = (invoice_number IS NULL)))),
    CONSTRAINT ck_quotes_values CHECK (((company_id > 0) AND (valid_until >= issue_date) AND (subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total >= (0)::numeric))),
    CONSTRAINT quotes_status_check CHECK ((status IN ('OPEN', 'EXPIRED', 'REJECTED', 'INVOICED')))
);

CREATE TABLE public.reconciled_movements (
    id uuid NOT NULL,
    account_id uuid NOT NULL,
    line_id uuid NOT NULL,
    movement_id uuid NOT NULL
);

CREATE TABLE public.recurring_invoice_lines (
    recurring_invoice_id uuid NOT NULL,
    discount numeric(18,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    itbis numeric(18,2) NOT NULL,
    itbis_exempt boolean NOT NULL,
    itbis_rate numeric(5,2) NOT NULL,
    product_id uuid NOT NULL,
    product_name character varying(200) NOT NULL,
    product_type character varying(20) NOT NULL,
    quantity numeric(18,4) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    unit character varying(20),
    unit_price numeric(18,2) NOT NULL,
    line_index integer NOT NULL,
    CONSTRAINT ck_recurring_invoice_lines_values CHECK (((quantity > (0)::numeric) AND (unit_price >= (0)::numeric) AND ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)) AND ((itbis_rate >= (0)::numeric) AND (itbis_rate <= (100)::numeric)) AND ((NOT itbis_exempt) OR (itbis_rate = (0)::numeric)))),
    CONSTRAINT recurring_invoice_lines_line_index_check CHECK ((line_index >= 0)),
    CONSTRAINT recurring_invoice_lines_product_type_check CHECK ((product_type IN ('PRODUCT', 'SERVICE')))
);

CREATE TABLE public.recurring_invoices (
    id uuid NOT NULL,
    company_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    credit_days integer NOT NULL,
    customer_id uuid NOT NULL,
    customer_name character varying(200) NOT NULL,
    customer_tax_id character varying(11),
    day_of_month integer NOT NULL,
    discount numeric(18,2) NOT NULL,
    end_date date,
    frequency character varying(20) NOT NULL,
    idempotency_key uuid NOT NULL,
    income_type character varying(20),
    itbis numeric(18,2) NOT NULL,
    last_invoice_id uuid,
    last_invoice_number character varying(20),
    next_date date NOT NULL,
    notes character varying(1000),
    search_text text NOT NULL,
    status character varying(20) NOT NULL,
    subtotal numeric(18,2) NOT NULL,
    total numeric(18,2) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_recurring_invoices_status CHECK (((status IN ('ACTIVE', 'PAUSED', 'FINISHED')) AND (((status)::text = 'FINISHED'::text) = ((end_date IS NOT NULL) AND (next_date > end_date))))),
    CONSTRAINT ck_recurring_invoices_values CHECK (((company_id > 0) AND ((day_of_month >= 1) AND (day_of_month <= 31)) AND ((credit_days >= 0) AND (credit_days <= 365)) AND (subtotal >= (0)::numeric) AND (discount >= (0)::numeric) AND (itbis >= (0)::numeric) AND (total >= (0)::numeric) AND ((last_invoice_id IS NULL) = (last_invoice_number IS NULL)))),
    CONSTRAINT recurring_invoices_frequency_check CHECK ((frequency IN ('MONTHLY', 'BIMONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'ANNUAL'))),
    CONSTRAINT recurring_invoices_income_type_check CHECK ((income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER'))),
    CONSTRAINT recurring_invoices_status_check CHECK ((status IN ('ACTIVE', 'PAUSED', 'FINISHED')))
);

CREATE TABLE public.rejected_movement_messages (
    topic character varying(249) NOT NULL,
    partition_no integer NOT NULL,
    kafka_offset bigint NOT NULL,
    event_id character varying(100),
    reason character varying(200) NOT NULL,
    received_at timestamp with time zone NOT NULL
);

CREATE TABLE public.reminder_settings (
    company_id bigint NOT NULL,
    checked_on date NOT NULL,
    days character varying(40) NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    updated_by uuid NOT NULL
);

CREATE TABLE public.supplier_payment_movements (
    payment_id uuid NOT NULL,
    company_id bigint NOT NULL,
    number character varying(20) NOT NULL,
    payment_date date NOT NULL,
    concept character varying(200) NOT NULL,
    category character varying(100) NOT NULL,
    method character varying(20),
    amount numeric(18,2) NOT NULL,
    supplier_name character varying(200) NOT NULL,
    reference character varying(50),
    notes character varying(500),
    purchase_id uuid NOT NULL,
    created_by_name character varying(200),
    created_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone NOT NULL,
    account_id uuid,
    note_kind character varying(10),
    CONSTRAINT supplier_payment_movements_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT supplier_payment_movements_company_id_check CHECK ((company_id > 0)),
    CONSTRAINT supplier_payment_movements_method_check CHECK ((method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))),
    CONSTRAINT supplier_payment_movements_note_kind_check CHECK ((note_kind IN ('CREDIT', 'DEBIT')))
);

ALTER TABLE ONLY public.bank_statement_lines
    ADD CONSTRAINT bank_statement_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.cash_collection_tenders
    ADD CONSTRAINT cash_collection_tenders_pkey PRIMARY KEY (collection_id, "position");

ALTER TABLE ONLY public.cash_collections
    ADD CONSTRAINT cash_collections_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.cash_sequences
    ADD CONSTRAINT cash_sequences_pkey PRIMARY KEY (company_id, kind);

ALTER TABLE ONLY public.cash_sessions
    ADD CONSTRAINT cash_sessions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.collection_reminders
    ADD CONSTRAINT collection_reminders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.credit_note_lines
    ADD CONSTRAINT credit_note_lines_pkey PRIMARY KEY (credit_note_id, line_index);

ALTER TABLE ONLY public.credit_note_sequences
    ADD CONSTRAINT credit_note_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.credit_notes
    ADD CONSTRAINT credit_notes_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.electronic_invoices
    ADD CONSTRAINT electronic_invoices_pkey PRIMARY KEY (invoice_id);

ALTER TABLE ONLY public.electronic_simulations
    ADD CONSTRAINT electronic_simulations_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.invoice_lines
    ADD CONSTRAINT invoice_lines_pkey PRIMARY KEY (invoice_id, line_index);

ALTER TABLE ONLY public.invoice_payments
    ADD CONSTRAINT invoice_payments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.invoice_sequences
    ADD CONSTRAINT invoice_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.invoice_usage
    ADD CONSTRAINT invoice_usage_pkey PRIMARY KEY (company_id, month);

ALTER TABLE ONLY public.invoices
    ADD CONSTRAINT invoices_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.it1_drafts
    ADD CONSTRAINT it1_drafts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.manual_movements
    ADD CONSTRAINT manual_movements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.money_accounts
    ADD CONSTRAINT money_accounts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.movement_sequences
    ADD CONSTRAINT movement_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.movement_supports
    ADD CONSTRAINT movement_supports_pkey PRIMARY KEY (movement_id);

ALTER TABLE ONLY public.ncf_sequences
    ADD CONSTRAINT ncf_sequences_pkey PRIMARY KEY (company_id, series);

ALTER TABLE ONLY public.ncf_voids
    ADD CONSTRAINT ncf_voids_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.outbox_events
    ADD CONSTRAINT outbox_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.payment_sequences
    ADD CONSTRAINT payment_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.quote_lines
    ADD CONSTRAINT quote_lines_pkey PRIMARY KEY (quote_id, line_index);

ALTER TABLE ONLY public.quote_sequences
    ADD CONSTRAINT quote_sequences_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.quotes
    ADD CONSTRAINT quotes_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.reconciled_movements
    ADD CONSTRAINT reconciled_movements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.recurring_invoice_lines
    ADD CONSTRAINT recurring_invoice_lines_pkey PRIMARY KEY (recurring_invoice_id, line_index);

ALTER TABLE ONLY public.recurring_invoices
    ADD CONSTRAINT recurring_invoices_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.rejected_movement_messages
    ADD CONSTRAINT rejected_movement_messages_pkey PRIMARY KEY (topic, partition_no, kafka_offset);

ALTER TABLE ONLY public.reminder_settings
    ADD CONSTRAINT reminder_settings_pkey PRIMARY KEY (company_id);

ALTER TABLE ONLY public.supplier_payment_movements
    ADD CONSTRAINT supplier_payment_movements_pkey PRIMARY KEY (payment_id);

ALTER TABLE ONLY public.it1_drafts
    ADD CONSTRAINT uk_it1_drafts UNIQUE (company_id, month);

CREATE INDEX idx_outbox_pending_events ON public.outbox_events USING btree (next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text);

CREATE INDEX idx_outbox_processing_lease ON public.outbox_events USING btree (locked_until) WHERE ((status)::text = 'PROCESSING'::text);

CREATE INDEX ix_cash_collections_session ON public.cash_collections USING btree (company_id, session_id, created_at);

CREATE INDEX ix_cash_sessions_opened ON public.cash_sessions USING btree (company_id, opened_at DESC);

CREATE INDEX ix_credit_notes_cash_session ON public.credit_notes USING btree (cash_session_id) WHERE (cash_session_id IS NOT NULL);

CREATE INDEX ix_credit_notes_invoice ON public.credit_notes USING btree (company_id, invoice_id, number);

CREATE INDEX ix_electronic_invoices_due ON public.electronic_invoices USING btree (next_attempt_at) WHERE (next_attempt_at IS NOT NULL);

CREATE INDEX ix_invoice_payments_date ON public.invoice_payments USING btree (company_id, payment_date);

CREATE INDEX ix_invoice_payments_invoice ON public.invoice_payments USING btree (company_id, invoice_id, payment_date);

CREATE INDEX ix_invoices_cash_session ON public.invoices USING btree (cash_session_id) WHERE (cash_session_id IS NOT NULL);

CREATE INDEX ix_invoices_company_issue_date ON public.invoices USING btree (company_id, issue_date DESC, number DESC);

CREATE INDEX ix_invoices_company_open_accounts ON public.invoices USING btree (company_id, due_date, number) WHERE ((status IN ('ISSUED', 'OPENING_BALANCE')) AND ((payment_condition)::text = 'CREDIT'::text));

CREATE INDEX ix_invoices_company_sales ON public.invoices USING btree (company_id, issue_date DESC, number DESC) WHERE ((status)::text = 'ISSUED'::text);

CREATE INDEX ix_manual_movements_date ON public.manual_movements USING btree (company_id, movement_date);

CREATE INDEX ix_ncf_voids_company_series ON public.ncf_voids USING btree (company_id, series, from_number);

CREATE INDEX ix_ncf_voids_due ON public.ncf_voids USING btree (next_attempt_at) WHERE (next_attempt_at IS NOT NULL);

CREATE INDEX ix_quotes_company_created_at ON public.quotes USING btree (company_id, created_at DESC);

CREATE INDEX ix_reconciled_movements_line ON public.reconciled_movements USING btree (line_id);

CREATE INDEX ix_recurring_invoices_company_created_at ON public.recurring_invoices USING btree (company_id, created_at DESC);

CREATE INDEX ix_recurring_invoices_due ON public.recurring_invoices USING btree (next_date) WHERE ((status)::text = 'ACTIVE'::text);

CREATE INDEX ix_supplier_payment_movements_date ON public.supplier_payment_movements USING btree (company_id, payment_date);

CREATE UNIQUE INDEX uk_bank_statement_lines ON public.bank_statement_lines USING btree (account_id, line_date, amount, description, reference, occurrence);

CREATE UNIQUE INDEX uk_cash_collections_company_key ON public.cash_collections USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_cash_collections_company_number ON public.cash_collections USING btree (company_id, number);

CREATE UNIQUE INDEX uk_cash_sessions_close_key ON public.cash_sessions USING btree (company_id, close_idempotency_key) WHERE (close_idempotency_key IS NOT NULL);

CREATE UNIQUE INDEX uk_cash_sessions_company_number ON public.cash_sessions USING btree (company_id, number);

CREATE UNIQUE INDEX uk_cash_sessions_one_open ON public.cash_sessions USING btree (company_id, cashier_id) WHERE ((status)::text = 'OPEN'::text);

CREATE UNIQUE INDEX uk_cash_sessions_open_key ON public.cash_sessions USING btree (company_id, open_idempotency_key);

CREATE UNIQUE INDEX uk_collection_reminders_invoice_day ON public.collection_reminders USING btree (company_id, invoice_id, sent_on);

CREATE UNIQUE INDEX uk_credit_notes_company_idempotency_key ON public.credit_notes USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_credit_notes_company_ncf ON public.credit_notes USING btree (company_id, ncf);

CREATE UNIQUE INDEX uk_credit_notes_company_number ON public.credit_notes USING btree (company_id, number);

CREATE UNIQUE INDEX uk_invoice_payments_company_idempotency_key ON public.invoice_payments USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_invoice_payments_company_number ON public.invoice_payments USING btree (company_id, number);

CREATE UNIQUE INDEX uk_invoices_company_idempotency_key ON public.invoices USING btree (company_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);

CREATE UNIQUE INDEX uk_invoices_company_ncf ON public.invoices USING btree (company_id, ncf) WHERE (ncf IS NOT NULL);

CREATE UNIQUE INDEX uk_invoices_company_own_number ON public.invoices USING btree (company_id, number) WHERE ((status)::text <> 'OPENING_BALANCE'::text);

CREATE UNIQUE INDEX uk_invoices_opening_customer_number ON public.invoices USING btree (company_id, customer_id, lower((number)::text)) WHERE ((status)::text = 'OPENING_BALANCE'::text);

CREATE UNIQUE INDEX uk_invoices_quote ON public.invoices USING btree (quote_id) WHERE (quote_id IS NOT NULL);

CREATE UNIQUE INDEX uk_manual_movements_company_idempotency_key ON public.manual_movements USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_manual_movements_company_number ON public.manual_movements USING btree (company_id, number);

CREATE UNIQUE INDEX uk_money_accounts_company_code ON public.money_accounts USING btree (company_id, code);

CREATE UNIQUE INDEX uk_money_accounts_company_name ON public.money_accounts USING btree (company_id, lower((name)::text));

CREATE UNIQUE INDEX uk_quotes_company_idempotency_key ON public.quotes USING btree (company_id, idempotency_key);

CREATE UNIQUE INDEX uk_quotes_company_number ON public.quotes USING btree (company_id, number);

CREATE UNIQUE INDEX uk_reconciled_movements ON public.reconciled_movements USING btree (movement_id, account_id);

CREATE UNIQUE INDEX uk_recurring_invoices_idempotency_key ON public.recurring_invoices USING btree (company_id, idempotency_key);

ALTER TABLE ONLY public.electronic_invoices
    ADD CONSTRAINT electronic_invoices_credit_note_ref_fkey FOREIGN KEY (credit_note_ref) REFERENCES public.credit_notes(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.electronic_invoices
    ADD CONSTRAINT electronic_invoices_invoice_ref_fkey FOREIGN KEY (invoice_ref) REFERENCES public.invoices(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.quote_lines
    ADD CONSTRAINT fk7x8jcnlqyu8td3b2adw0k1say FOREIGN KEY (quote_id) REFERENCES public.quotes(id);

ALTER TABLE ONLY public.bank_statement_lines
    ADD CONSTRAINT fk_bank_statement_lines_account FOREIGN KEY (account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.cash_collection_tenders
    ADD CONSTRAINT fk_cash_collection_tenders_payment FOREIGN KEY (payment_id) REFERENCES public.invoice_payments(id);

ALTER TABLE ONLY public.cash_collections
    ADD CONSTRAINT fk_cash_collections_invoice FOREIGN KEY (invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.cash_collections
    ADD CONSTRAINT fk_cash_collections_session FOREIGN KEY (session_id) REFERENCES public.cash_sessions(id);

ALTER TABLE ONLY public.collection_reminders
    ADD CONSTRAINT fk_collection_reminders_invoice FOREIGN KEY (invoice_id) REFERENCES public.invoices(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.credit_notes
    ADD CONSTRAINT fk_credit_notes_invoice FOREIGN KEY (invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.credit_notes
    ADD CONSTRAINT fk_credit_notes_refund_account FOREIGN KEY (refund_account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.invoice_payments
    ADD CONSTRAINT fk_invoice_payments_account FOREIGN KEY (account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.invoice_payments
    ADD CONSTRAINT fk_invoice_payments_invoice FOREIGN KEY (invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.invoices
    ADD CONSTRAINT fk_invoices_payment_account FOREIGN KEY (payment_account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.invoices
    ADD CONSTRAINT fk_invoices_recurring_invoice FOREIGN KEY (recurring_invoice_id) REFERENCES public.recurring_invoices(id);

ALTER TABLE ONLY public.manual_movements
    ADD CONSTRAINT fk_manual_movements_account FOREIGN KEY (account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.manual_movements
    ADD CONSTRAINT fk_manual_movements_destination_account FOREIGN KEY (destination_account_id) REFERENCES public.money_accounts(id);

ALTER TABLE ONLY public.movement_supports
    ADD CONSTRAINT fk_movement_supports_movement FOREIGN KEY (movement_id) REFERENCES public.manual_movements(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.quotes
    ADD CONSTRAINT fk_quotes_invoice FOREIGN KEY (invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.reconciled_movements
    ADD CONSTRAINT fk_reconciled_movements_line FOREIGN KEY (line_id) REFERENCES public.bank_statement_lines(id);

ALTER TABLE ONLY public.recurring_invoices
    ADD CONSTRAINT fk_recurring_invoices_last_invoice FOREIGN KEY (last_invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.credit_note_lines
    ADD CONSTRAINT fkhc7gj5bbecw36l3577howbbfv FOREIGN KEY (credit_note_id) REFERENCES public.credit_notes(id);

ALTER TABLE ONLY public.cash_collection_tenders
    ADD CONSTRAINT fknms9vlmn30ranjje27sqbdqr2 FOREIGN KEY (collection_id) REFERENCES public.cash_collections(id);

ALTER TABLE ONLY public.recurring_invoice_lines
    ADD CONSTRAINT fko6xvccdlnwj5dlv1uhglxhx1j FOREIGN KEY (recurring_invoice_id) REFERENCES public.recurring_invoices(id);

ALTER TABLE ONLY public.invoice_lines
    ADD CONSTRAINT fksgudq2lwpa9wc92a23nggah1w FOREIGN KEY (invoice_id) REFERENCES public.invoices(id);

ALTER TABLE ONLY public.supplier_payment_movements
    ADD CONSTRAINT supplier_payment_movements_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.money_accounts(id);

INSERT INTO public.money_accounts (id, company_id, code, name, type, active, created_at, starting_balance, starting_date)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'GENERAL_CASH', 'Caja general', 'CASH', TRUE, now(), NULL, NULL),
       ('22222222-2222-2222-2222-222222222222', 10, 'BANCO_POPULAR', 'Banco Popular', 'BANK', TRUE, now(), 100, '2026-11-30');

-- 1000 + 180 of ITBIS; 118 credited and 500 collected.
INSERT INTO public.invoice_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.ncf_sequences (company_id, series, last_value, range_end, expires_on)
VALUES (10, 'E31', 1, 500, '2027-12-31');
INSERT INTO public.ncf_voids (id, company_id, series, from_number, to_number, reason, void_type, created_at, created_by,
                              created_by_name, version)
VALUES ('44444444-4444-4444-4444-444444444444', 10, 'B01', 5, 6, 'Dañados', 'SEQUENCE_ERROR', now(), '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', 0);
INSERT INTO public.invoice_usage (company_id, month, issued) VALUES (10, '2026-12-01', 1);
INSERT INTO public.invoices (id, company_id, number, status, receipt_type, ncf, customer_id, customer_name,
                             customer_tax_id, issue_date, due_date, payment_condition, payment_status, subtotal, discount,
                             itbis, total, credited, balance, issuer_name, issuer_tax_id, search_text, idempotency_key,
                             created_by, created_at, updated_at, version)
VALUES ('55555555-5555-5555-5555-555555555555', 10, 'FAC-000001', 'ISSUED', 'CREDITO_FISCAL', 'E310000000001', '66666666-6666-6666-6666-666666666666',
        'Ferreteria', '131000001', '2026-12-01', '2026-12-31', 'CREDIT', 'PARTIAL', 1000, 0, 180, 1180, 118, 562,
        'Mi empresa', '131000002', 'ferreteria', '55555555-5555-5555-5555-555555555555', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 2);
INSERT INTO public.invoice_lines (invoice_id, line_index, product_id, product_name, product_type, quantity,
    unit_price, discount_percent, discount, itbis_exempt, itbis_rate, itbis, subtotal, total)
VALUES ('55555555-5555-5555-5555-555555555555', 0, '33333333-3333-3333-3333-333333333333', 'Tinta', 'PRODUCT', 10, 100, 0, 0, FALSE, 18, 180, 1000, 1180);

INSERT INTO public.payment_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.invoice_payments (id, company_id, number, invoice_id, account_id, amount, method, payment_date,
                                     idempotency_key, created_by, created_by_name, created_at)
VALUES ('77777777-7777-7777-7777-777777777777', 10, 'REC-000001', '55555555-5555-5555-5555-555555555555', '11111111-1111-1111-1111-111111111111', 500,
        'CASH', '2026-12-02', '77777777-7777-7777-7777-777777777777', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());
INSERT INTO public.collection_reminders (id, company_id, invoice_id, sent_on, created_at)
VALUES ('88888888-8888-8888-8888-888888888888', 10, '55555555-5555-5555-5555-555555555555', '2026-12-30', now());
INSERT INTO public.reminder_settings (company_id, days, checked_on, updated_at, updated_by)
VALUES (10, '0,7', '2026-12-30', now(), '16e6b328-d953-4ebc-a277-c301a0ac182d');

INSERT INTO public.credit_note_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.credit_notes (id, company_id, number, ncf, invoice_id, invoice_number, invoice_ncf, customer_id,
                                 customer_name, issue_date, issuer_name, issuer_tax_id, reason, subtotal, discount, itbis,
                                 total, refunded, restocked, idempotency_key, created_by, created_by_name, created_at)
VALUES ('99999999-9999-9999-9999-999999999999', 10, 'NCR-000001', 'E340000000001', '55555555-5555-5555-5555-555555555555', 'FAC-000001',
        'E310000000001', '66666666-6666-6666-6666-666666666666', 'Ferreteria', '2026-12-03', 'Mi empresa', '131000002',
        'Devolucion', 100, 0, 18, 118, 0, FALSE, '99999999-9999-9999-9999-999999999999', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());
INSERT INTO public.credit_note_lines (credit_note_id, line_index, invoice_line, product_id, product_name, product_type, quantity,
    unit_price, discount_percent, discount, itbis_exempt, itbis_rate, itbis, subtotal, total)
VALUES ('99999999-9999-9999-9999-999999999999', 0, 0, '33333333-3333-3333-3333-333333333333', 'Tinta', 'PRODUCT', 10, 100, 0, 0, FALSE, 18, 180, 1000, 1180);

INSERT INTO public.electronic_simulations (company_id, result) VALUES (10, 'ACCEPTED');
INSERT INTO public.electronic_invoices (invoice_id, document_type, company_id, issuer_tax_id, status, attempts, simulated,
                                        created_at)
VALUES ('55555555-5555-5555-5555-555555555555', NULL, 10, '131000002', 'ACCEPTED', 1, TRUE, now()),
       ('99999999-9999-9999-9999-999999999999', 'CREDIT_NOTE', 10, '131000002', 'ACCEPTED', 1, TRUE, now());

INSERT INTO public.it1_drafts (id, company_id, month, import_itbis, import_itbis_proportional, adjustment_count,
                               adjustment_amount, card_withheld, state_withheld, compensable, previous_credit,
                               payments_on_account, compensations, withholding_payments_on_account, new_credit,
                               updated_at, updated_by)
VALUES ('11111111-1111-1111-1111-111111111111', 10, '2026-12', 0, 0, 0, 0, 0, 0, 0, 25, 0, 0, 0, 0, now(), '16e6b328-d953-4ebc-a277-c301a0ac182d');

INSERT INTO public.quote_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.quotes (id, company_id, number, status, customer_id, customer_name, issue_date, valid_until, subtotal,
                           discount, itbis, total, invoice_id, invoice_number, search_text, idempotency_key, created_by,
                           created_at, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'COT-000001', 'INVOICED', '66666666-6666-6666-6666-666666666666',
        'Ferreteria', '2026-12-01', '2026-12-15', 1000, 0, 180, 1180, '55555555-5555-5555-5555-555555555555',
        'FAC-000001', 'ferreteria', '11111111-1111-1111-1111-111111111111', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 1);
INSERT INTO public.quote_lines (quote_id, line_index, product_id, product_name, product_type, quantity,
    unit_price, discount_percent, discount, itbis_exempt, itbis_rate, itbis, subtotal, total)
VALUES ('11111111-1111-1111-1111-111111111111', 0, '33333333-3333-3333-3333-333333333333', 'Tinta', 'PRODUCT', 10, 100, 0, 0, FALSE, 18, 180, 1000, 1180);

INSERT INTO public.recurring_invoices (id, company_id, status, frequency, day_of_month, credit_days, next_date,
                                       customer_id, customer_name, subtotal, discount, itbis, total, search_text,
                                       idempotency_key, created_by, created_at, updated_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'ACTIVE', 'MONTHLY', 1, 30, '2027-01-01', '66666666-6666-6666-6666-666666666666',
        'Ferreteria', 1000, 0, 180, 1180, 'ferreteria', '11111111-1111-1111-1111-111111111111', '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), now(), 0);
INSERT INTO public.recurring_invoice_lines (recurring_invoice_id, line_index, product_id, product_name, product_type, quantity,
    unit_price, discount_percent, discount, itbis_exempt, itbis_rate, itbis, subtotal, total)
VALUES ('11111111-1111-1111-1111-111111111111', 0, '33333333-3333-3333-3333-333333333333', 'Tinta', 'PRODUCT', 10, 100, 0, 0, FALSE, 18, 180, 1000, 1180);

INSERT INTO public.cash_sequences (company_id, kind, last_value) VALUES (10, 'SESSION', 1), (10, 'COLLECTION', 1);
INSERT INTO public.cash_sessions (id, company_id, number, status, cashier_id, cashier_name, opening_float, cash_received,
                                  cash_change, collected, collections_count, other_methods, open_idempotency_key,
                                  opened_at, version)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'CAJ-000001', 'OPEN', '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', 1000, 500,
        0, 500, 1, 0, '11111111-1111-1111-1111-111111111111', now(), 1);
INSERT INTO public.cash_collections (id, company_id, number, session_id, invoice_id, invoice_number, customer_name,
                                     applied, received, change_given, idempotency_key, created_by, created_at)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'RCJ-000001', '11111111-1111-1111-1111-111111111111', '55555555-5555-5555-5555-555555555555',
        'FAC-000001', 'Ferreteria', 500, 500, 0, '11111111-1111-1111-1111-111111111111', '16e6b328-d953-4ebc-a277-c301a0ac182d', now());
INSERT INTO public.cash_collection_tenders (collection_id, "position", amount, method, payment_id)
VALUES ('11111111-1111-1111-1111-111111111111', 0, 500, 'CASH', '77777777-7777-7777-7777-777777777777');

INSERT INTO public.movement_sequences (company_id, last_value) VALUES (10, 1);
INSERT INTO public.manual_movements (id, company_id, number, type, account_id, destination_account_id, amount, concept,
                                     movement_date, idempotency_key, created_by, created_by_name, created_at)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'MOV-000001', 'INTERNAL_TRANSFER', '11111111-1111-1111-1111-111111111111',
        '22222222-2222-2222-2222-222222222222', 200, 'Deposito', '2026-12-04', '11111111-1111-1111-1111-111111111111',
        '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana', now());
INSERT INTO public.movement_supports (movement_id, company_id, content, content_type, file_name, size, uploaded_at,
                                      uploaded_by, uploaded_by_name)
VALUES ('11111111-1111-1111-1111-111111111111', 10, '\x0102', 'application/pdf', 'deposito.pdf', 2, now(), '16e6b328-d953-4ebc-a277-c301a0ac182d', 'Ana');
INSERT INTO public.supplier_payment_movements (payment_id, company_id, number, payment_date, concept, category, method,
                                               amount, supplier_name, purchase_id, created_by_name, created_at,
                                               received_at, account_id)
VALUES ('11111111-1111-1111-1111-111111111111', 10, 'PAG-000001', '2026-12-05', 'Pago', 'Compras de mercancía', 'CASH', 50,
        'Suministros', '22222222-2222-2222-2222-222222222222', 'Ana', now(), now(), '11111111-1111-1111-1111-111111111111');
INSERT INTO public.rejected_movement_messages (topic, partition_no, kafka_offset, reason, received_at)
VALUES ('purchasing.supplier-payments.v1', 0, 3, 'INVALID_PAYLOAD', now());

INSERT INTO public.bank_statement_lines (id, company_id, account_id, line_date, amount, description, reference,
                                         occurrence, imported_at, imported_by, reconciled_at, reconciled_by_name)
VALUES ('11111111-1111-1111-1111-111111111111', 10, '22222222-2222-2222-2222-222222222222', '2026-12-04', 200, 'Deposito', '', 1,
        now(), '16e6b328-d953-4ebc-a277-c301a0ac182d', now(), 'Ana');
INSERT INTO public.reconciled_movements (id, account_id, line_id, movement_id)
VALUES ('11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '11111111-1111-1111-1111-111111111111',
        '11111111-1111-1111-1111-111111111111');

INSERT INTO public.outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                                  payload, status, attempts, next_attempt_at, created_at, updated_at, published_at)
VALUES ('11111111-1111-1111-1111-111111111111', 'SALES_INVOICE', '55555555-5555-5555-5555-555555555555', 'test.event', 1,
        'test.topic', '10', '{"a": 1}', 'PUBLISHED', 1, now(), now(), now(), now());
