-- Schema of purchasing-service when Flyway was introduced: what Hibernate and the old startup scripts had created.
-- Databases that already existed are marked as version 1 without running it (spring.flyway.baseline-on-migrate).
-- A merged migration is never edited: a mistake is fixed with another one.

-- ===== Suppliers =====
CREATE TABLE suppliers (
    id               UUID           PRIMARY KEY,
    address          VARCHAR(300),
    category         VARCHAR(40),
    company_id       BIGINT         NOT NULL,
    contact_name     VARCHAR(150),
    created_at       TIMESTAMPTZ(6) NOT NULL,
    created_by       UUID           NOT NULL,
    credit_term_days INT,
    email            VARCHAR(254),
    name             VARCHAR(200)   NOT NULL,
    notes            VARCHAR(1000),
    payment_term     VARCHAR(20)    NOT NULL,
    phone            VARCHAR(20),
    status           VARCHAR(20)    NOT NULL,
    supply_type      VARCHAR(20)    NOT NULL,
    tax_id           VARCHAR(11),
    updated_at       TIMESTAMPTZ(6) NOT NULL,
    version          BIGINT         NOT NULL,
    CONSTRAINT suppliers_category_check
        CHECK (category IN ('MATERIALS_AND_SUPPLIES', 'TECHNOLOGY_EQUIPMENT', 'MERCHANDISE', 'FOOD_AND_BEVERAGES',
            'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER')),
    CONSTRAINT suppliers_payment_term_check CHECK (payment_term IN ('CASH', 'CREDIT', 'BOTH')),
    CONSTRAINT suppliers_status_check CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT suppliers_supply_type_check CHECK (supply_type IN ('PRODUCTS', 'SERVICES', 'BOTH')),
    CONSTRAINT ck_suppliers_company_id_positive CHECK (company_id > 0),
    CONSTRAINT ck_suppliers_tax_id_digits CHECK (tax_id IS NULL OR tax_id ~ '^([0-9]{9}|[0-9]{11})$'),
    -- Credit term: 15/30/60/90 with CREDIT or BOTH; no term with CASH (same rule as SupplierPolicy). The IS NOT NULL is
    -- necessary: "NULL IN (...)" is NULL and a CHECK with a NULL result is taken as satisfied.
    CONSTRAINT ck_suppliers_credit_term
        CHECK ((payment_term = 'CASH' AND credit_term_days IS NULL)
            OR (payment_term <> 'CASH' AND credit_term_days IS NOT NULL AND credit_term_days IN (15, 30, 60, 90)))
);

-- The document (national ID or RNC, digits only) is unique within each company; a supplier without a document does not
-- compete. It is the real guarantee against concurrent creations: the service's previous check only gives a better
-- message.
CREATE UNIQUE INDEX uk_suppliers_company_tax_id ON suppliers (company_id, tax_id) WHERE tax_id IS NOT NULL;

-- List per company sorted by name.
CREATE INDEX ix_suppliers_company_name ON suppliers (company_id, lower(name));

-- ===== Purchases, expenses and assets =====
-- Sequence per company (PurchaseNumberSequence).
CREATE TABLE purchase_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE purchases (
    id                      UUID           PRIMARY KEY,
    asset_category          VARCHAR(30),
    balance                 NUMERIC(18, 2) NOT NULL,
    isr_amount              NUMERIC(18, 2),
    isr_base                NUMERIC(18, 2),
    isr_concept             VARCHAR(30),
    isr_rate                NUMERIC(5, 2),
    itbis_amount            NUMERIC(18, 2),
    itbis_base              NUMERIC(18, 2),
    itbis_concept           VARCHAR(30),
    itbis_rate              NUMERIC(5, 2),
    company_id              BIGINT         NOT NULL,
    concept                 VARCHAR(200)   NOT NULL,
    cost_type               VARCHAR(30),
    created_at              TIMESTAMPTZ(6) NOT NULL,
    created_by              UUID           NOT NULL,
    credited                NUMERIC(18, 2),
    debited                 NUMERIC(18, 2),
    discount                NUMERIC(18, 2) NOT NULL,
    document_date           DATE           NOT NULL,
    due_date                DATE,
    expense_amount          NUMERIC(18, 2),
    expense_category        VARCHAR(30),
    expense_concept         VARCHAR(200),
    expense_itbis_rate      NUMERIC(5, 2),
    idempotency_key         UUID,
    isr_withheld            NUMERIC(18, 2),
    itbis                   NUMERIC(18, 2) NOT NULL,
    itbis_withheld          NUMERIC(18, 2),
    line_count              INT            NOT NULL,
    ncf                     VARCHAR(13),
    notes                   VARCHAR(1000),
    number                  VARCHAR(20)    NOT NULL,
    payment_account_id      UUID,
    payment_condition       VARCHAR(20)    NOT NULL,
    payment_method          VARCHAR(20),
    payment_reference       VARCHAR(50),
    payment_status          VARCHAR(20),
    receipt_type            VARCHAR(30)    NOT NULL,
    reception_status        VARCHAR(20),
    search_text             TEXT           NOT NULL,
    services_amount         NUMERIC(18, 2),
    status                  VARCHAR(20)    NOT NULL,
    subtotal                NUMERIC(18, 2) NOT NULL,
    supplier_id             UUID           NOT NULL,
    supplier_invoice_number VARCHAR(50),
    supplier_name           VARCHAR(200)   NOT NULL,
    selective_tax           NUMERIC(18, 2),
    other_taxes             NUMERIC(18, 2),
    legal_tip               NUMERIC(18, 2),
    itbis_to_cost           NUMERIC(18, 2),
    itbis_proportional      NUMERIC(18, 2),
    total                   NUMERIC(18, 2) NOT NULL,
    type                    VARCHAR(20)    NOT NULL,
    updated_at              TIMESTAMPTZ(6) NOT NULL,
    version                 BIGINT         NOT NULL,
    warehouse               VARCHAR(100),
    CONSTRAINT purchases_type_check CHECK (type IN ('PURCHASE', 'EXPENSE', 'ASSET')),
    CONSTRAINT purchases_status_check CHECK (status IN ('DRAFT', 'REGISTERED', 'OPENING_BALANCE')),
    CONSTRAINT purchases_asset_category_check
        CHECK (asset_category IN ('IT_EQUIPMENT', 'FURNITURE', 'MACHINERY', 'VEHICLES', 'OTHER')),
    CONSTRAINT purchases_expense_category_check
        CHECK (expense_category IN ('ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE', 'ADVERTISING',
            'PROFESSIONAL_SERVICES', 'OTHER')),
    CONSTRAINT purchases_cost_type_check
        CHECK (cost_type IN ('PERSONNEL', 'WORK_SUPPLIES_SERVICES', 'LEASES', 'FIXED_ASSETS', 'REPRESENTATION',
            'OTHER_DEDUCTIONS', 'FINANCIAL', 'EXTRAORDINARY', 'COST_OF_SALES', 'ASSET_ACQUISITION', 'INSURANCE')),
    CONSTRAINT purchases_receipt_type_check
        CHECK (receipt_type IN ('CREDITO_FISCAL', 'CONSUMO', 'COMPRAS', 'GASTOS_MENORES', 'OTRO')),
    CONSTRAINT purchases_payment_condition_check CHECK (payment_condition IN ('CASH', 'CREDIT')),
    CONSTRAINT purchases_payment_method_check CHECK (payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT purchases_payment_status_check CHECK (payment_status IN ('PAID', 'PENDING', 'PARTIAL')),
    CONSTRAINT purchases_reception_status_check CHECK (reception_status IN ('PENDING', 'COMPLETE', 'PARTIAL')),
    CONSTRAINT purchases_isr_concept_check
        CHECK (isr_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL',
            'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY')),
    CONSTRAINT purchases_itbis_concept_check
        CHECK (itbis_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL',
            'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY')),
    CONSTRAINT ck_purchases_company_id_positive CHECK (company_id > 0),
    CONSTRAINT ck_purchases_amounts
        CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0
            AND COALESCE(debited, 0) >= 0 AND COALESCE(credited, 0) BETWEEN 0 AND total + COALESCE(debited, 0)
            AND balance <= total + COALESCE(debited, 0) - COALESCE(credited, 0)),
    -- Data of the 606.
    CONSTRAINT ck_purchases_dgii
        CHECK (cost_type IS NOT NULL AND services_amount IS NOT NULL
            AND services_amount >= 0 AND services_amount <= subtotal - discount
            AND (type <> 'PURCHASE' OR services_amount = 0)),
    -- What the 606 asks for besides the ITBIS invoiced (same rule as PurchasePolicy). Without a value it is zero.
    CONSTRAINT ck_purchases_taxes
        CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0
            AND COALESCE(itbis_to_cost, 0) >= 0 AND COALESCE(itbis_proportional, 0) >= 0
            AND COALESCE(itbis_to_cost, 0) + COALESCE(itbis_proportional, 0) <= itbis),
    -- Due date: required with CREDIT (not before the document); none with CASH (same rule as PurchasePolicy).
    CONSTRAINT ck_purchases_due_date
        CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= document_date)
            OR (payment_condition = 'CASH' AND due_date IS NULL)),
    -- A draft has no payment status; a registered document always does. An opening balance is a payable.
    CONSTRAINT ck_purchases_payment_status
        CHECK ((status = 'DRAFT' AND payment_status IS NULL) OR (status = 'REGISTERED' AND payment_status IS NOT NULL)
            OR (status = 'OPENING_BALANCE' AND payment_status IS NOT NULL AND payment_condition = 'CREDIT')),
    -- Payment status consistent with the balance in the registered documents, counting their supplier notes.
    CONSTRAINT ck_purchases_payment_status_balance
        CHECK (payment_status IS NULL
            OR (payment_status = 'PAID' AND balance = 0)
            OR (payment_status = 'PENDING' AND balance = total + COALESCE(debited, 0) - COALESCE(credited, 0))
            OR (payment_status = 'PARTIAL' AND balance > 0
                AND balance < total + COALESCE(debited, 0) - COALESCE(credited, 0))),
    -- Payment method and account only in the cash ones; in a registered document, both or neither (those from before
    -- they were requested). The account belongs to Billing Service: without a foreign key.
    CONSTRAINT ck_purchases_cash_payment
        CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
            AND (payment_condition = 'CASH'
                OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
            AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL))),
    -- Withheld when paying in cash. Each tax, with its four pieces of data or none.
    CONSTRAINT ck_purchases_withholding
        CHECK (num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)
            AND num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)
            AND (isr_concept IS NULL AND itbis_concept IS NULL
                OR (status = 'REGISTERED' AND payment_condition = 'CASH'))
            AND COALESCE(isr_withheld, 0) >= 0 AND COALESCE(itbis_withheld, 0) >= 0)
);

-- The number is unique within each company: final guarantee of the sequence. An opening balance carries the number of the
-- supplier's invoice: it is only unique per supplier.
CREATE UNIQUE INDEX uk_purchases_company_own_number ON purchases (company_id, number)
    WHERE status <> 'OPENING_BALANCE';
CREATE UNIQUE INDEX uk_purchases_opening_supplier_number ON purchases (company_id, supplier_id, lower(number))
    WHERE status = 'OPENING_BALANCE';

-- Idempotent creation: the same key in the company is the same registered document (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_purchases_company_idempotency_key ON purchases (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- List per company sorted by document date and number.
CREATE INDEX ix_purchases_company_document_date ON purchases (company_id, document_date DESC, number DESC);

-- List of accounts payable: documents registered on credit and opening balances, by due date.
CREATE INDEX ix_purchases_company_open_accounts ON purchases (company_id, due_date, number)
    WHERE status IN ('REGISTERED', 'OPENING_BALANCE') AND payment_condition = 'CREDIT';

-- Purchase of a received invoice: it is searched by supplier and e-NCF.
CREATE INDEX ix_purchases_company_supplier_ncf ON purchases (company_id, supplier_id, ncf) WHERE ncf IS NOT NULL;

CREATE TABLE purchase_lines (
    purchase_id      UUID           NOT NULL,
    description      VARCHAR(200),
    discount         NUMERIC(18, 2) NOT NULL,
    discount_percent NUMERIC(5, 2)  NOT NULL,
    itbis            NUMERIC(18, 2) NOT NULL,
    itbis_rate       NUMERIC(5, 2)  NOT NULL,
    product_id       UUID,
    product_name     VARCHAR(200),
    quantity         NUMERIC(18, 4) NOT NULL,
    subtotal         NUMERIC(18, 2) NOT NULL,
    total            NUMERIC(18, 2) NOT NULL,
    unit_cost        NUMERIC(18, 2) NOT NULL,
    line_index       INT            NOT NULL,
    PRIMARY KEY (purchase_id, line_index),
    CONSTRAINT fk6g7pnc6oq338s465fh8ym425w FOREIGN KEY (purchase_id) REFERENCES purchases (id),
    CONSTRAINT purchase_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT ck_purchase_lines_values
        CHECK (quantity > 0 AND unit_cost >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100)
);

-- ===== Receipts of goods =====
-- A purchase can be received in several deliveries.
CREATE TABLE purchase_reception_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE purchase_receptions (
    id              UUID           PRIMARY KEY,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    created_by_name VARCHAR(200)   NOT NULL,
    idempotency_key UUID           NOT NULL,
    notes           VARCHAR(500),
    number          VARCHAR(20)    NOT NULL,
    purchase_id     UUID           NOT NULL,
    reception_date  DATE           NOT NULL,
    CONSTRAINT fk_purchase_receptions_purchase FOREIGN KEY (purchase_id) REFERENCES purchases (id)
);

CREATE UNIQUE INDEX uk_purchase_receptions_company_number ON purchase_receptions (company_id, number);
CREATE UNIQUE INDEX uk_purchase_receptions_company_idempotency_key ON purchase_receptions (company_id, idempotency_key);
CREATE INDEX ix_purchase_receptions_purchase ON purchase_receptions (company_id, purchase_id, number);

CREATE TABLE purchase_reception_lines (
    reception_id UUID           NOT NULL,
    product_id   UUID           NOT NULL,
    product_name VARCHAR(200)   NOT NULL,
    quantity     NUMERIC(18, 4) NOT NULL,
    line_index   INT            NOT NULL,
    PRIMARY KEY (reception_id, line_index),
    CONSTRAINT fk62a63hn9iovqwa1544teupt1v FOREIGN KEY (reception_id) REFERENCES purchase_receptions (id),
    CONSTRAINT purchase_reception_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT ck_purchase_reception_lines_quantity CHECK (quantity > 0)
);

-- ===== Supplier payments =====
-- Sequence of payment receipts per company (SupplierPaymentNumberSequence).
CREATE TABLE supplier_payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE purchase_payments (
    id              UUID           PRIMARY KEY,
    account_id      UUID,
    amount          NUMERIC(18, 2) NOT NULL,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    created_by_name VARCHAR(200)   NOT NULL,
    idempotency_key UUID           NOT NULL,
    method          VARCHAR(20)    NOT NULL,
    notes           VARCHAR(500),
    number          VARCHAR(20)    NOT NULL,
    payment_date    DATE           NOT NULL,
    purchase_id     UUID           NOT NULL,
    reference       VARCHAR(50),
    isr_amount      NUMERIC(18, 2),
    isr_base        NUMERIC(18, 2),
    isr_concept     VARCHAR(30),
    isr_rate        NUMERIC(5, 2),
    itbis_amount    NUMERIC(18, 2),
    itbis_base      NUMERIC(18, 2),
    itbis_concept   VARCHAR(30),
    itbis_rate      NUMERIC(5, 2),
    CONSTRAINT fk_purchase_payments_purchase FOREIGN KEY (purchase_id) REFERENCES purchases (id),
    CONSTRAINT purchase_payments_method_check CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT purchase_payments_isr_concept_check
        CHECK (isr_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL',
            'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY')),
    CONSTRAINT purchase_payments_itbis_concept_check
        CHECK (itbis_concept IN ('ISR_RENT', 'ISR_FEES', 'ISR_OTHER', 'ISR_TECHNICAL', 'ITBIS_INDIVIDUAL',
            'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY')),
    CONSTRAINT ck_purchase_payments_values
        CHECK (company_id > 0 AND amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
            AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL)),
    -- Each tax, with its four pieces of data or none; a payment always moves some money.
    CONSTRAINT ck_purchase_payments_withholding
        CHECK (num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)
            AND num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)
            AND COALESCE(isr_amount, 0) >= 0 AND COALESCE(itbis_amount, 0) >= 0
            AND COALESCE(isr_amount, 0) + COALESCE(itbis_amount, 0) < amount)
);

-- The receipt number is unique within each company: final guarantee of the sequence.
CREATE UNIQUE INDEX uk_purchase_payments_company_number ON purchase_payments (company_id, number);

-- Idempotent payment: the same key in the company is the same payment (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_purchase_payments_company_idempotency_key ON purchase_payments (company_id, idempotency_key);

-- History of a registered document and "Pagado en el periodo".
CREATE INDEX ix_purchase_payments_purchase ON purchase_payments (company_id, purchase_id, payment_date);
CREATE INDEX ix_purchase_payments_date ON purchase_payments (company_id, payment_date);

-- Percentage on the services without ITBIS (ISR_*) or on the ITBIS invoiced (ITBIS_*). A rate change is a new row with
-- its date: the previous one is still valid for the payments from before.
CREATE TABLE withholding_rates (
    concept    VARCHAR(30) NOT NULL,
    valid_from DATE NOT NULL,
    rate       NUMERIC(5, 2) NOT NULL CHECK (rate > 0 AND rate <= 100),
    PRIMARY KEY (concept, valid_from)
);

-- ISR: Codigo Tributario art. 309 and, from 2026-07-01, Ley 30-26 (technicians: 15 % on 20 % of the payment = 3 %).
-- Read in secondary sources that quote the DGII. ITBIS: Reglamento 293-11 art. 25, Normas 02-05 and 07-09.
INSERT INTO withholding_rates (concept, valid_from, rate) VALUES
    ('ISR_RENT', DATE '2012-01-01', 10), ('ISR_RENT', DATE '2026-07-01', 15),
    ('ISR_FEES', DATE '2012-01-01', 10), ('ISR_FEES', DATE '2026-07-01', 15),
    ('ISR_OTHER', DATE '2012-01-01', 10), ('ISR_OTHER', DATE '2026-07-01', 15),
    ('ISR_TECHNICAL', DATE '2012-01-01', 2), ('ISR_TECHNICAL', DATE '2026-07-01', 3),
    ('ITBIS_INDIVIDUAL', DATE '2012-01-01', 100),
    ('ITBIS_PROFESSIONAL', DATE '2012-01-01', 30),
    ('ITBIS_SECURITY', DATE '2012-01-01', 100);

-- ===== Supplier credit and debit notes =====
-- Sequence per company (SupplierNoteNumberSequence).
CREATE TABLE supplier_note_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE supplier_notes (
    id                 UUID           PRIMARY KEY,
    company_id         BIGINT         NOT NULL,
    created_at         TIMESTAMPTZ(6) NOT NULL,
    created_by         UUID           NOT NULL,
    created_by_name    VARCHAR(200)   NOT NULL,
    goods_amount       NUMERIC(18, 2) NOT NULL,
    idempotency_key    UUID           NOT NULL,
    itbis              NUMERIC(18, 2) NOT NULL,
    kind               VARCHAR(10)    NOT NULL,
    ncf                VARCHAR(13)    NOT NULL,
    note_date          DATE           NOT NULL,
    number             VARCHAR(20)    NOT NULL,
    payment_account_id UUID,
    payment_method     VARCHAR(20),
    payment_reference  VARCHAR(50),
    purchase_id        UUID           NOT NULL,
    reason             VARCHAR(500)   NOT NULL,
    services_amount    NUMERIC(18, 2) NOT NULL,
    settled            NUMERIC(18, 2) NOT NULL,
    supplier_id        UUID           NOT NULL,
    selective_tax      NUMERIC(18, 2),
    other_taxes        NUMERIC(18, 2),
    legal_tip          NUMERIC(18, 2),
    total              NUMERIC(18, 2) NOT NULL,
    CONSTRAINT fk_supplier_notes_purchase FOREIGN KEY (purchase_id) REFERENCES purchases (id),
    CONSTRAINT supplier_notes_kind_check CHECK (kind IN ('CREDIT', 'DEBIT')),
    CONSTRAINT supplier_notes_payment_method_check CHECK (payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT ck_supplier_notes_values
        CHECK (company_id > 0 AND goods_amount >= 0 AND services_amount >= 0 AND itbis >= 0
            AND COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0
            AND goods_amount + services_amount > 0
            AND total = goods_amount + services_amount + itbis
                + COALESCE(selective_tax, 0) + COALESCE(other_taxes, 0) + COALESCE(legal_tip, 0)
            AND settled BETWEEN 0 AND total
            AND ((kind = 'CREDIT' AND ncf ~ '^(B04[0-9]{8}|E34[0-9]{10})$')
                OR (kind = 'DEBIT' AND ncf ~ '^(B03[0-9]{8}|E33[0-9]{10})$'))),
    -- The money that moves carries payment method and account; without money, neither.
    CONSTRAINT ck_supplier_notes_settlement
        CHECK ((settled > 0) = (payment_method IS NOT NULL) AND (settled > 0) = (payment_account_id IS NOT NULL)
            AND (payment_method IS NULL OR payment_method NOT IN ('TRANSFER', 'CHECK')
                OR payment_reference IS NOT NULL))
);

CREATE UNIQUE INDEX uk_supplier_notes_company_number ON supplier_notes (company_id, number);

-- Idempotent recording: the same key in the company is the same note (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_supplier_notes_company_idempotency_key ON supplier_notes (company_id, idempotency_key);

-- A supplier does not repeat an NCF: the same note is not recorded twice.
CREATE UNIQUE INDEX uk_supplier_notes_supplier_ncf ON supplier_notes (company_id, supplier_id, ncf);

CREATE INDEX ix_supplier_notes_purchase ON supplier_notes (company_id, purchase_id, number);

CREATE TABLE supplier_note_lines (
    note_id      UUID           NOT NULL,
    product_id   UUID           NOT NULL,
    product_name VARCHAR(200)   NOT NULL,
    quantity     NUMERIC(18, 4) NOT NULL,
    line_index   INT            NOT NULL,
    PRIMARY KEY (note_id, line_index),
    CONSTRAINT fk7q47mihqoi5cb1k590wr3nncg FOREIGN KEY (note_id) REFERENCES supplier_notes (id),
    CONSTRAINT supplier_note_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT ck_supplier_note_lines_quantity CHECK (quantity > 0)
);

-- ===== Electronic invoices received =====
CREATE TABLE received_invoices (
    id                UUID           PRIMARY KEY,
    company_id        BIGINT         NOT NULL,
    discount          NUMERIC(18, 2) NOT NULL,
    due_date          DATE,
    issue_date        DATE           NOT NULL,
    issuer_name       VARCHAR(200)   NOT NULL,
    issuer_tax_id     VARCHAR(11)    NOT NULL,
    itbis             NUMERIC(18, 2) NOT NULL,
    ncf               VARCHAR(13)    NOT NULL,
    next_attempt_at   TIMESTAMPTZ(6),
    payment_condition VARCHAR(20)    NOT NULL,
    reason            VARCHAR(250),
    received_at       TIMESTAMPTZ(6) NOT NULL,
    responded_at      TIMESTAMPTZ(6),
    responded_by      UUID,
    responded_by_name VARCHAR(200),
    response_sent_at  TIMESTAMPTZ(6),
    search_text       VARCHAR(300)   NOT NULL,
    status            VARCHAR(20)    NOT NULL,
    subtotal          NUMERIC(18, 2) NOT NULL,
    selective_tax     NUMERIC(18, 2),
    other_taxes       NUMERIC(18, 2),
    legal_tip         NUMERIC(18, 2),
    total             NUMERIC(18, 2) NOT NULL,
    version           BIGINT         NOT NULL,
    CONSTRAINT received_invoices_payment_condition_check CHECK (payment_condition IN ('CASH', 'CREDIT')),
    CONSTRAINT received_invoices_status_check CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_received_invoices_values
        CHECK (company_id > 0 AND ncf ~ '^E31[0-9]{10}$' AND issuer_tax_id ~ '^([0-9]{9}|[0-9]{11})$'),
    CONSTRAINT ck_received_invoices_response
        CHECK ((status = 'PENDING') = (responded_at IS NULL) AND (status = 'REJECTED') = (reason IS NOT NULL)
            AND (status <> 'PENDING' OR (response_sent_at IS NULL AND next_attempt_at IS NULL)))
);

-- The invoicing provider may deliver the same invoice more than once.
CREATE UNIQUE INDEX uk_received_invoices_company_issuer_ncf ON received_invoices (company_id, issuer_tax_id, ncf);

CREATE INDEX ix_received_invoices_company_received ON received_invoices (company_id, received_at DESC);

-- Responses to be sent (ReceivedInvoiceResponder).
CREATE INDEX ix_received_invoices_due ON received_invoices (next_attempt_at) WHERE next_attempt_at IS NOT NULL;

CREATE TABLE received_invoice_lines (
    received_invoice_id UUID           NOT NULL,
    description         VARCHAR(1000)  NOT NULL,
    discount_percent    NUMERIC(5, 2)  NOT NULL,
    itbis_rate          NUMERIC(5, 2)  NOT NULL,
    quantity            NUMERIC(18, 4) NOT NULL,
    total               NUMERIC(18, 2) NOT NULL,
    unit_price          NUMERIC(18, 2) NOT NULL,
    line_index          INT            NOT NULL,
    PRIMARY KEY (received_invoice_id, line_index),
    CONSTRAINT fkaxg609ydyefpmvmedshjg5q59 FOREIGN KEY (received_invoice_id) REFERENCES received_invoices (id),
    CONSTRAINT received_invoice_lines_line_index_check CHECK (line_index >= 0)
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
