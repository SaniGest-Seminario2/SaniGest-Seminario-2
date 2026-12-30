-- Schema of billing-service when Flyway was introduced: what Hibernate and the old startup scripts had created.
-- Databases that already existed are marked as version 1 without running it (spring.flyway.baseline-on-migrate).
-- A merged migration is never edited: a mistake is fixed with another one.

-- ===== Money accounts =====
-- Only the initial ones carry the code (MoneyAccountRepository.insertDefaults).
CREATE TABLE money_accounts (
    id               UUID           PRIMARY KEY,
    active           BOOLEAN        NOT NULL,
    code             VARCHAR(30),
    company_id       BIGINT         NOT NULL,
    created_at       TIMESTAMPTZ(6) NOT NULL,
    name             VARCHAR(60)    NOT NULL,
    starting_balance NUMERIC(18, 2),
    starting_date    DATE,
    type             VARCHAR(20)    NOT NULL,
    CONSTRAINT money_accounts_type_check CHECK (type IN ('CASH', 'BANK', 'CARD')),
    -- Opening balance: amount and date, or neither.
    CONSTRAINT ck_money_accounts_starting_balance
        CHECK ((starting_balance IS NULL) = (starting_date IS NULL)
            AND (starting_balance IS NULL OR starting_balance >= 0))
);

CREATE UNIQUE INDEX uk_money_accounts_company_name ON money_accounts (company_id, lower(name));
CREATE UNIQUE INDEX uk_money_accounts_company_code ON money_accounts (company_id, code);

-- ===== Invoices =====
-- Internal sequence per company (InvoiceNumberSequence).
CREATE TABLE invoice_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- NCF sequence per company and series (NcfSequence). range_end and expires_on are the range authorized by the DGII and
-- its expiry; NULL = no limit loaded (only the 8 digits of the format). last_value = 0: nothing issued yet.
CREATE TABLE ncf_sequences (
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    series     VARCHAR(3) NOT NULL
        CHECK (series IN ('B01', 'B02', 'B04', 'B14', 'B15', 'E31', 'E32', 'E34', 'E44', 'E45')),
    last_value BIGINT NOT NULL CHECK (last_value >= 0),
    range_end  BIGINT CHECK (range_end IS NULL OR range_end BETWEEN 1 AND 9999999999),
    expires_on DATE,
    PRIMARY KEY (company_id, series)
);

-- Numbers voided without being used (VoidedRange). They are not undone: they are never issued or loaded again.
CREATE TABLE ncf_voids (
    id              UUID           PRIMARY KEY,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    created_by_name VARCHAR(255)   NOT NULL,
    from_number     BIGINT         NOT NULL,
    issuer_tax_id   VARCHAR(11),
    message         VARCHAR(500),
    next_attempt_at TIMESTAMPTZ(6),
    reason          VARCHAR(500)   NOT NULL,
    series          VARCHAR(3)     NOT NULL,
    status          VARCHAR(30),
    to_number       BIGINT         NOT NULL,
    void_type       VARCHAR(30),
    version         BIGINT         NOT NULL,
    CONSTRAINT ncf_voids_status_check
        CHECK (status IN ('PENDING', 'IN_PROCESS', 'ACCEPTED', 'ACCEPTED_CONDITIONAL', 'REJECTED')),
    CONSTRAINT ncf_voids_void_type_check
        CHECK (void_type IN ('DAMAGED_PREPRINTED', 'PREPRINTING_ERROR', 'DEFECTIVE_PRINTING', 'SEQUENCE_ERROR',
            'CLOSED_BUSINESS', 'LOST_OR_STOLEN')),
    CONSTRAINT ck_ncf_voids_values
        CHECK (from_number >= 1 AND to_number >= from_number AND (status IS NULL) = (issuer_tax_id IS NULL))
);

CREATE INDEX ix_ncf_voids_company_series ON ncf_voids (company_id, series, from_number);
CREATE INDEX ix_ncf_voids_due ON ncf_voids (next_attempt_at) WHERE next_attempt_at IS NOT NULL;

-- Invoices issued per calendar month, for the plan's limit (InvoiceQuota).
CREATE TABLE invoice_usage (
    company_id BIGINT NOT NULL CHECK (company_id > 0),
    month      DATE   NOT NULL,
    issued     INT    NOT NULL CHECK (issued > 0),
    PRIMARY KEY (company_id, month)
);

CREATE TABLE invoices (
    id                   UUID           PRIMARY KEY,
    balance              NUMERIC(18, 2) NOT NULL,
    cash_session_id      UUID,
    company_id           BIGINT         NOT NULL,
    created_at           TIMESTAMPTZ(6) NOT NULL,
    created_by           UUID           NOT NULL,
    credited             NUMERIC(18, 2),
    customer_id          UUID           NOT NULL,
    customer_name        VARCHAR(200)   NOT NULL,
    customer_tax_id      VARCHAR(11),
    discount             NUMERIC(18, 2) NOT NULL,
    due_date             DATE,
    idempotency_key      UUID,
    income_type          VARCHAR(20),
    isr_withheld         NUMERIC(18, 2),
    issue_date           DATE           NOT NULL,
    issuer_legal_name    VARCHAR(255),
    issuer_address       VARCHAR(500),
    issuer_municipality  VARCHAR(150),
    issuer_province      VARCHAR(150),
    issuer_email         VARCHAR(254),
    issuer_name          VARCHAR(255),
    issuer_tax_id        VARCHAR(11),
    itbis                NUMERIC(18, 2) NOT NULL,
    itbis_withheld       NUMERIC(18, 2),
    ncf                  VARCHAR(13),
    ncf_expires_on       DATE,
    notes                VARCHAR(1000),
    number               VARCHAR(20)    NOT NULL,
    payment_account_id   UUID,
    payment_condition    VARCHAR(20)    NOT NULL,
    payment_method       VARCHAR(20),
    payment_reference    VARCHAR(50),
    payment_status       VARCHAR(20),
    quote_id             UUID,
    quote_number         VARCHAR(30),
    receipt_type         VARCHAR(30)    NOT NULL,
    recurring_invoice_id UUID,
    search_text          TEXT           NOT NULL,
    status               VARCHAR(20)    NOT NULL,
    subtotal             NUMERIC(18, 2) NOT NULL,
    selective_tax        NUMERIC(18, 2),
    other_taxes          NUMERIC(18, 2),
    legal_tip            NUMERIC(18, 2),
    total                NUMERIC(18, 2) NOT NULL,
    updated_at           TIMESTAMPTZ(6) NOT NULL,
    version              BIGINT         NOT NULL,
    -- Account of the cash sales. It is NULL in what was recorded before it was requested: it is not made up.
    CONSTRAINT fk_invoices_payment_account FOREIGN KEY (payment_account_id) REFERENCES money_accounts (id),
    CONSTRAINT invoices_status_check CHECK (status IN ('DRAFT', 'ISSUED', 'OPENING_BALANCE')),
    CONSTRAINT invoices_receipt_type_check
        CHECK (receipt_type IN ('CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL')),
    CONSTRAINT invoices_income_type_check
        CHECK (income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER')),
    CONSTRAINT invoices_payment_condition_check CHECK (payment_condition IN ('CASH', 'CREDIT')),
    CONSTRAINT invoices_payment_method_check CHECK (payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT invoices_payment_status_check CHECK (payment_status IN ('PAID', 'PENDING', 'PARTIAL')),
    CONSTRAINT ck_invoices_company_id_positive CHECK (company_id > 0),
    CONSTRAINT ck_invoices_amounts
        CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0
            AND COALESCE(credited, 0) BETWEEN 0 AND total AND balance <= total - COALESCE(credited, 0)),
    -- Legal tip and other taxes, inside the total (same rule as InvoicePolicy). Without a value it is zero.
    CONSTRAINT ck_invoices_taxes
        CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0),
    -- Due date: required with CREDIT (not before the issue date); none with CASH (same rule as InvoicePolicy).
    CONSTRAINT ck_invoices_due_date
        CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= issue_date)
            OR (payment_condition = 'CASH' AND due_date IS NULL)),
    -- A draft has no NCF or collection status; an issued one always does. An opening balance is a receivable without an
    -- NCF.
    CONSTRAINT ck_invoices_issued_fields
        CHECK ((status = 'DRAFT' AND ncf IS NULL AND payment_status IS NULL)
            OR (status = 'ISSUED' AND ncf IS NOT NULL AND payment_status IS NOT NULL)
            OR (status = 'OPENING_BALANCE' AND ncf IS NULL AND payment_status IS NOT NULL
                AND payment_condition = 'CREDIT')),
    -- NCF: series according to the receipt + 8 digits; e-NCF: + 10 digits.
    CONSTRAINT ck_invoices_ncf_series
        CHECK (ncf IS NULL
            OR (receipt_type = 'CREDITO_FISCAL' AND ncf ~ '^(B01[0-9]{8}|E31[0-9]{10})$')
            OR (receipt_type = 'CONSUMIDOR_FINAL' AND ncf ~ '^(B02[0-9]{8}|E32[0-9]{10})$')
            OR (receipt_type = 'REGIMEN_ESPECIAL' AND ncf ~ '^(B14[0-9]{8}|E44[0-9]{10})$')
            OR (receipt_type = 'GUBERNAMENTAL' AND ncf ~ '^(B15[0-9]{8}|E45[0-9]{10})$')),
    -- All but final consumer require the customer's document; a special regime does not pay ITBIS.
    CONSTRAINT ck_invoices_tax_credit_customer
        CHECK ((receipt_type = 'CONSUMIDOR_FINAL' OR customer_tax_id IS NOT NULL)
            AND (receipt_type <> 'REGIMEN_ESPECIAL' OR itbis = 0)),
    -- Payment method and account only in the cash ones; in an issued one, both or neither (the earlier ones).
    CONSTRAINT ck_invoices_cash_payment
        CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
            AND (payment_condition = 'CASH'
                OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
            AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL))),
    -- Payment status consistent with the balance in the issued ones.
    CONSTRAINT ck_invoices_payment_status_balance
        CHECK (payment_status IS NULL
            OR (payment_status = 'PAID' AND balance = 0)
            OR (payment_status = 'PENDING' AND balance = total - COALESCE(credited, 0))
            OR (payment_status = 'PARTIAL' AND balance > 0 AND balance < total - COALESCE(credited, 0)))
);

-- The internal number is unique within each company: final guarantee of the sequence. An opening balance carries the
-- number it had in the previous system, which may match one of our own: it is only unique per customer.
CREATE UNIQUE INDEX uk_invoices_company_own_number ON invoices (company_id, number) WHERE status <> 'OPENING_BALANCE';
CREATE UNIQUE INDEX uk_invoices_opening_customer_number ON invoices (company_id, customer_id, lower(number))
    WHERE status = 'OPENING_BALANCE';

-- An NCF is not repeated in the company (drafts have none).
CREATE UNIQUE INDEX uk_invoices_company_ncf ON invoices (company_id, ncf) WHERE ncf IS NOT NULL;

-- Idempotent creation: the same key in the company is the same invoice (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_invoices_company_idempotency_key ON invoices (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- A quote ends up in a single invoice.
CREATE UNIQUE INDEX uk_invoices_quote ON invoices (quote_id) WHERE quote_id IS NOT NULL;

-- List per company sorted by issue date and number.
CREATE INDEX ix_invoices_company_issue_date ON invoices (company_id, issue_date DESC, number DESC);

-- Sales: only issued ones, by issue date.
CREATE INDEX ix_invoices_company_sales ON invoices (company_id, issue_date DESC, number DESC) WHERE status = 'ISSUED';

-- List of accounts receivable: issued on credit and opening balances, by due date.
CREATE INDEX ix_invoices_company_open_accounts ON invoices (company_id, due_date, number)
    WHERE status IN ('ISSUED', 'OPENING_BALANCE') AND payment_condition = 'CREDIT';

CREATE INDEX ix_invoices_cash_session ON invoices (cash_session_id) WHERE cash_session_id IS NOT NULL;

CREATE TABLE invoice_lines (
    invoice_id       UUID           NOT NULL,
    discount         NUMERIC(18, 2) NOT NULL,
    discount_percent NUMERIC(5, 2)  NOT NULL,
    itbis            NUMERIC(18, 2) NOT NULL,
    itbis_exempt     BOOLEAN        NOT NULL,
    itbis_rate       NUMERIC(5, 2)  NOT NULL,
    product_id       UUID           NOT NULL,
    product_name     VARCHAR(200)   NOT NULL,
    product_type     VARCHAR(20)    NOT NULL,
    quantity         NUMERIC(18, 4) NOT NULL,
    subtotal         NUMERIC(18, 2) NOT NULL,
    total            NUMERIC(18, 2) NOT NULL,
    unit             VARCHAR(20),
    unit_price       NUMERIC(18, 2) NOT NULL,
    line_index       INT            NOT NULL,
    PRIMARY KEY (invoice_id, line_index),
    CONSTRAINT fksgudq2lwpa9wc92a23nggah1w FOREIGN KEY (invoice_id) REFERENCES invoices (id),
    CONSTRAINT invoice_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT invoice_lines_product_type_check CHECK (product_type IN ('PRODUCT', 'SERVICE')),
    CONSTRAINT ck_invoice_lines_values
        CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
            AND (NOT itbis_exempt OR itbis_rate = 0))
);

-- ===== Collections =====
-- Sequence of receipts per company (PaymentNumberSequence).
CREATE TABLE payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE invoice_payments (
    id              UUID           PRIMARY KEY,
    account_id      UUID,
    amount          NUMERIC(18, 2) NOT NULL,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    created_by_name VARCHAR(200)   NOT NULL,
    idempotency_key UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    isr_withheld    NUMERIC(18, 2),
    itbis_withheld  NUMERIC(18, 2),
    method          VARCHAR(20),
    notes           VARCHAR(500),
    number          VARCHAR(20)    NOT NULL,
    payment_date    DATE           NOT NULL,
    reference       VARCHAR(50),
    CONSTRAINT fk_invoice_payments_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id),
    -- It is NULL in what was recorded before the account was requested: it is not made up.
    CONSTRAINT fk_invoice_payments_account FOREIGN KEY (account_id) REFERENCES money_accounts (id),
    CONSTRAINT invoice_payments_method_check CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT ck_invoice_payments_values
        CHECK (company_id > 0 AND amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
            AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL)),
    -- What the customer withheld goes inside the amount. If it is all of it no money came in: neither payment method nor
    -- account.
    CONSTRAINT ck_invoice_payments_withheld
        CHECK (COALESCE(isr_withheld, 0) >= 0 AND COALESCE(itbis_withheld, 0) >= 0
            AND COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) <= amount
            AND (COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) = amount) = (method IS NULL)
            AND (method IS NOT NULL OR account_id IS NULL))
);

-- The receipt number is unique within each company: final guarantee of the sequence.
CREATE UNIQUE INDEX uk_invoice_payments_company_number ON invoice_payments (company_id, number);

-- Idempotent collection: the same key in the company is the same collection (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_invoice_payments_company_idempotency_key ON invoice_payments (company_id, idempotency_key);

-- History of an invoice and "Cobrado en el periodo".
CREATE INDEX ix_invoice_payments_invoice ON invoice_payments (company_id, invoice_id, payment_date);
CREATE INDEX ix_invoice_payments_date ON invoice_payments (company_id, payment_date);

-- Payment reminders. They are deleted with an opening balance imported by mistake. The automatic ones have no user.
CREATE TABLE collection_reminders (
    id         UUID           PRIMARY KEY,
    company_id BIGINT         NOT NULL,
    created_at TIMESTAMPTZ(6) NOT NULL,
    invoice_id UUID           NOT NULL,
    sent_by    UUID,
    sent_on    DATE           NOT NULL,
    CONSTRAINT fk_collection_reminders_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE CASCADE
);

-- One per receivable and day.
CREATE UNIQUE INDEX uk_collection_reminders_invoice_day ON collection_reminders (company_id, invoice_id, sent_on);

CREATE TABLE reminder_settings (
    company_id BIGINT         PRIMARY KEY,
    checked_on DATE           NOT NULL,
    days       VARCHAR(40)    NOT NULL,
    updated_at TIMESTAMPTZ(6) NOT NULL,
    updated_by UUID           NOT NULL
);

-- ===== Credit notes =====
-- Sequence per company (CreditNoteNumberSequence).
CREATE TABLE credit_note_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE credit_notes (
    id                  UUID           PRIMARY KEY,
    cash_session_id     UUID,
    company_id          BIGINT         NOT NULL,
    created_at          TIMESTAMPTZ(6) NOT NULL,
    created_by          UUID           NOT NULL,
    created_by_name     VARCHAR(200)   NOT NULL,
    customer_id         UUID           NOT NULL,
    customer_name       VARCHAR(200)   NOT NULL,
    customer_tax_id     VARCHAR(11),
    discount            NUMERIC(18, 2) NOT NULL,
    idempotency_key     UUID           NOT NULL,
    income_type         VARCHAR(20),
    invoice_id          UUID           NOT NULL,
    invoice_ncf         VARCHAR(13)    NOT NULL,
    invoice_number      VARCHAR(20)    NOT NULL,
    issue_date          DATE           NOT NULL,
    issuer_legal_name   VARCHAR(255),
    issuer_address      VARCHAR(500),
    issuer_municipality VARCHAR(150),
    issuer_province     VARCHAR(150),
    issuer_email        VARCHAR(254),
    issuer_name         VARCHAR(255)   NOT NULL,
    issuer_tax_id       VARCHAR(11)    NOT NULL,
    itbis               NUMERIC(18, 2) NOT NULL,
    itbis_excluded      BOOLEAN,
    ncf                 VARCHAR(13)    NOT NULL,
    number              VARCHAR(20)    NOT NULL,
    reason              VARCHAR(500)   NOT NULL,
    refund_account_id   UUID,
    refund_method       VARCHAR(20),
    refund_reference    VARCHAR(50),
    refunded            NUMERIC(18, 2) NOT NULL,
    restocked           BOOLEAN        NOT NULL,
    subtotal            NUMERIC(18, 2) NOT NULL,
    selective_tax       NUMERIC(18, 2),
    other_taxes         NUMERIC(18, 2),
    legal_tip           NUMERIC(18, 2),
    total               NUMERIC(18, 2) NOT NULL,
    CONSTRAINT fk_credit_notes_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id),
    CONSTRAINT fk_credit_notes_refund_account FOREIGN KEY (refund_account_id) REFERENCES money_accounts (id),
    CONSTRAINT credit_notes_income_type_check
        CHECK (income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER')),
    CONSTRAINT credit_notes_refund_method_check CHECK (refund_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT ck_credit_notes_values
        CHECK (company_id > 0 AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total > 0
            AND refunded BETWEEN 0 AND total AND ncf ~ '^(B04[0-9]{8}|E34[0-9]{10})$'),
    -- Those of the invoice, in proportion to what was credited. Without a value it is zero.
    CONSTRAINT ck_credit_notes_taxes
        CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0),
    -- A refund of money carries payment method and account; without a refund, neither.
    CONSTRAINT ck_credit_notes_refund
        CHECK ((refunded > 0) = (refund_method IS NOT NULL) AND (refunded > 0) = (refund_account_id IS NOT NULL)
            AND (refund_method IS NULL OR refund_method NOT IN ('TRANSFER', 'CHECK') OR refund_reference IS NOT NULL))
);

CREATE UNIQUE INDEX uk_credit_notes_company_number ON credit_notes (company_id, number);
CREATE UNIQUE INDEX uk_credit_notes_company_ncf ON credit_notes (company_id, ncf);

-- Idempotent recording: the same key in the company is the same note (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_credit_notes_company_idempotency_key ON credit_notes (company_id, idempotency_key);

CREATE INDEX ix_credit_notes_invoice ON credit_notes (company_id, invoice_id, number);
CREATE INDEX ix_credit_notes_cash_session ON credit_notes (cash_session_id) WHERE cash_session_id IS NOT NULL;

CREATE TABLE credit_note_lines (
    credit_note_id   UUID           NOT NULL,
    discount         NUMERIC(18, 2) NOT NULL,
    discount_percent NUMERIC(5, 2)  NOT NULL,
    itbis            NUMERIC(18, 2) NOT NULL,
    itbis_exempt     BOOLEAN        NOT NULL,
    itbis_rate       NUMERIC(5, 2)  NOT NULL,
    product_id       UUID           NOT NULL,
    product_name     VARCHAR(200)   NOT NULL,
    product_type     VARCHAR(20)    NOT NULL,
    quantity         NUMERIC(18, 4) NOT NULL,
    subtotal         NUMERIC(18, 2) NOT NULL,
    total            NUMERIC(18, 2) NOT NULL,
    unit             VARCHAR(20),
    unit_price       NUMERIC(18, 2) NOT NULL,
    invoice_line     INT            NOT NULL,
    line_index       INT            NOT NULL,
    PRIMARY KEY (credit_note_id, line_index),
    CONSTRAINT fkhc7gj5bbecw36l3577howbbfv FOREIGN KEY (credit_note_id) REFERENCES credit_notes (id),
    CONSTRAINT credit_note_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT credit_note_lines_product_type_check CHECK (product_type IN ('PRODUCT', 'SERVICE')),
    CONSTRAINT ck_credit_note_lines_values
        CHECK (invoice_line >= 0 AND quantity > 0 AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0)
);

-- ===== Electronic invoicing =====
-- Submissions to the DGII. The id is the invoice's or the credit note's (document_type; NULL = invoice): each generated
-- column has its FK.
CREATE TABLE electronic_invoices (
    invoice_id         UUID           PRIMARY KEY,
    attempts           INT            NOT NULL,
    company_id         BIGINT         NOT NULL,
    created_at         TIMESTAMPTZ(6) NOT NULL,
    document_type      VARCHAR(20),
    issuer_tax_id      VARCHAR(11)    NOT NULL,
    mail_company_email VARCHAR(254),
    mail_company_name  VARCHAR(255),
    mail_footer        TEXT,
    mail_to            VARCHAR(254),
    message            VARCHAR(500),
    next_attempt_at    TIMESTAMPTZ(6),
    qr_url             VARCHAR(1000),
    rejected_ncfs      TEXT,
    security_code      VARCHAR(20),
    signed_at          TIMESTAMPTZ(6),
    simulated          BOOLEAN        NOT NULL,
    status             VARCHAR(30)    NOT NULL,
    track_id           VARCHAR(100),
    invoice_ref UUID
        GENERATED ALWAYS AS (CASE WHEN document_type = 'CREDIT_NOTE' THEN NULL ELSE invoice_id END) STORED
        REFERENCES invoices (id) ON DELETE CASCADE,
    credit_note_ref UUID
        GENERATED ALWAYS AS (CASE WHEN document_type = 'CREDIT_NOTE' THEN invoice_id END) STORED
        REFERENCES credit_notes (id) ON DELETE CASCADE,
    CONSTRAINT electronic_invoices_document_type_check CHECK (document_type IN ('INVOICE', 'CREDIT_NOTE')),
    CONSTRAINT electronic_invoices_status_check
        CHECK (status IN ('PENDING', 'IN_PROCESS', 'ACCEPTED', 'ACCEPTED_CONDITIONAL', 'REJECTED'))
);

CREATE INDEX ix_electronic_invoices_due ON electronic_invoices (next_attempt_at) WHERE next_attempt_at IS NOT NULL;

-- Response of the simulated DGII per company (ElectronicSimulation). Development only.
CREATE TABLE electronic_simulations (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    result     VARCHAR(30) NOT NULL
);

-- ===== IT-1 =====
CREATE TABLE it1_drafts (
    id                              UUID           PRIMARY KEY,
    company_id                      BIGINT         NOT NULL,
    import_itbis                    NUMERIC(18, 2) NOT NULL,
    import_itbis_proportional       NUMERIC(18, 2) NOT NULL,
    adjustment_count                INT            NOT NULL,
    adjustment_amount               NUMERIC(18, 2) NOT NULL,
    card_withheld                   NUMERIC(18, 2) NOT NULL,
    state_withheld                  NUMERIC(18, 2) NOT NULL,
    compensable                     NUMERIC(18, 2) NOT NULL,
    previous_credit                 NUMERIC(18, 2) NOT NULL,
    payments_on_account             NUMERIC(18, 2) NOT NULL,
    compensations                   NUMERIC(18, 2) NOT NULL,
    withholding_payments_on_account NUMERIC(18, 2) NOT NULL,
    new_credit                      NUMERIC(18, 2) NOT NULL,
    month                           VARCHAR(7)     NOT NULL,
    updated_at                      TIMESTAMPTZ(6) NOT NULL,
    updated_by                      UUID           NOT NULL,
    CONSTRAINT uk_it1_drafts UNIQUE (company_id, month)
);

-- ===== Quotes =====
-- Sequence per company (QuoteNumberSequence).
CREATE TABLE quote_sequences (
    company_id BIGINT PRIMARY KEY CHECK (company_id > 0),
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE quotes (
    id              UUID           PRIMARY KEY,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    customer_id     UUID           NOT NULL,
    customer_name   VARCHAR(200)   NOT NULL,
    customer_tax_id VARCHAR(11),
    discount        NUMERIC(18, 2) NOT NULL,
    idempotency_key UUID           NOT NULL,
    invoice_id      UUID,
    invoice_number  VARCHAR(20),
    issue_date      DATE           NOT NULL,
    itbis           NUMERIC(18, 2) NOT NULL,
    notes           VARCHAR(1000),
    number          VARCHAR(30)    NOT NULL,
    search_text     TEXT           NOT NULL,
    status          VARCHAR(20)    NOT NULL,
    subtotal        NUMERIC(18, 2) NOT NULL,
    total           NUMERIC(18, 2) NOT NULL,
    updated_at      TIMESTAMPTZ(6) NOT NULL,
    valid_until     DATE           NOT NULL,
    version         BIGINT         NOT NULL,
    CONSTRAINT fk_quotes_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id),
    CONSTRAINT quotes_status_check CHECK (status IN ('OPEN', 'EXPIRED', 'REJECTED', 'INVOICED')),
    CONSTRAINT ck_quotes_values
        CHECK (company_id > 0 AND valid_until >= issue_date
            AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0),
    -- EXPIRED is calculated on read: it is never stored.
    CONSTRAINT ck_quotes_invoiced
        CHECK (status IN ('OPEN', 'REJECTED', 'INVOICED')
            AND (status = 'INVOICED') = (invoice_id IS NOT NULL)
            AND (invoice_id IS NULL) = (invoice_number IS NULL))
);

CREATE UNIQUE INDEX uk_quotes_company_number ON quotes (company_id, number);
CREATE UNIQUE INDEX uk_quotes_company_idempotency_key ON quotes (company_id, idempotency_key);
CREATE INDEX ix_quotes_company_created_at ON quotes (company_id, created_at DESC);

CREATE TABLE quote_lines (
    quote_id         UUID           NOT NULL,
    discount         NUMERIC(18, 2) NOT NULL,
    discount_percent NUMERIC(5, 2)  NOT NULL,
    itbis            NUMERIC(18, 2) NOT NULL,
    itbis_exempt     BOOLEAN        NOT NULL,
    itbis_rate       NUMERIC(5, 2)  NOT NULL,
    product_id       UUID           NOT NULL,
    product_name     VARCHAR(200)   NOT NULL,
    product_type     VARCHAR(20)    NOT NULL,
    quantity         NUMERIC(18, 4) NOT NULL,
    subtotal         NUMERIC(18, 2) NOT NULL,
    total            NUMERIC(18, 2) NOT NULL,
    unit             VARCHAR(20),
    unit_price       NUMERIC(18, 2) NOT NULL,
    line_index       INT            NOT NULL,
    PRIMARY KEY (quote_id, line_index),
    CONSTRAINT fk7x8jcnlqyu8td3b2adw0k1say FOREIGN KEY (quote_id) REFERENCES quotes (id),
    CONSTRAINT quote_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT quote_lines_product_type_check CHECK (product_type IN ('PRODUCT', 'SERVICE')),
    CONSTRAINT ck_quote_lines_values
        CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
            AND (NOT itbis_exempt OR itbis_rate = 0))
);

-- ===== Recurring invoices =====
CREATE TABLE recurring_invoices (
    id                  UUID           PRIMARY KEY,
    company_id          BIGINT         NOT NULL,
    created_at          TIMESTAMPTZ(6) NOT NULL,
    created_by          UUID           NOT NULL,
    credit_days         INT            NOT NULL,
    customer_id         UUID           NOT NULL,
    customer_name       VARCHAR(200)   NOT NULL,
    customer_tax_id     VARCHAR(11),
    day_of_month        INT            NOT NULL,
    discount            NUMERIC(18, 2) NOT NULL,
    end_date            DATE,
    frequency           VARCHAR(20)    NOT NULL,
    idempotency_key     UUID           NOT NULL,
    income_type         VARCHAR(20),
    itbis               NUMERIC(18, 2) NOT NULL,
    last_invoice_id     UUID,
    last_invoice_number VARCHAR(20),
    next_date           DATE           NOT NULL,
    notes               VARCHAR(1000),
    search_text         TEXT           NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    subtotal            NUMERIC(18, 2) NOT NULL,
    total               NUMERIC(18, 2) NOT NULL,
    updated_at          TIMESTAMPTZ(6) NOT NULL,
    version             BIGINT         NOT NULL,
    CONSTRAINT fk_recurring_invoices_last_invoice FOREIGN KEY (last_invoice_id) REFERENCES invoices (id),
    CONSTRAINT recurring_invoices_frequency_check
        CHECK (frequency IN ('MONTHLY', 'BIMONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'ANNUAL')),
    CONSTRAINT recurring_invoices_status_check CHECK (status IN ('ACTIVE', 'PAUSED', 'FINISHED')),
    CONSTRAINT recurring_invoices_income_type_check
        CHECK (income_type IN ('OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER')),
    CONSTRAINT ck_recurring_invoices_values
        CHECK (company_id > 0 AND day_of_month BETWEEN 1 AND 31 AND credit_days BETWEEN 0 AND 365
            AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0
            AND (last_invoice_id IS NULL) = (last_invoice_number IS NULL)),
    -- Finished: the next date goes past the end date.
    CONSTRAINT ck_recurring_invoices_status
        CHECK (status IN ('ACTIVE', 'PAUSED', 'FINISHED')
            AND (status = 'FINISHED') = (end_date IS NOT NULL AND next_date > end_date))
);

ALTER TABLE invoices ADD CONSTRAINT fk_invoices_recurring_invoice
    FOREIGN KEY (recurring_invoice_id) REFERENCES recurring_invoices (id);

CREATE UNIQUE INDEX uk_recurring_invoices_idempotency_key ON recurring_invoices (company_id, idempotency_key);
CREATE INDEX ix_recurring_invoices_company_created_at ON recurring_invoices (company_id, created_at DESC);

-- The task that creates the drafts.
CREATE INDEX ix_recurring_invoices_due ON recurring_invoices (next_date) WHERE status = 'ACTIVE';

CREATE TABLE recurring_invoice_lines (
    recurring_invoice_id UUID           NOT NULL,
    discount             NUMERIC(18, 2) NOT NULL,
    discount_percent     NUMERIC(5, 2)  NOT NULL,
    itbis                NUMERIC(18, 2) NOT NULL,
    itbis_exempt         BOOLEAN        NOT NULL,
    itbis_rate           NUMERIC(5, 2)  NOT NULL,
    product_id           UUID           NOT NULL,
    product_name         VARCHAR(200)   NOT NULL,
    product_type         VARCHAR(20)    NOT NULL,
    quantity             NUMERIC(18, 4) NOT NULL,
    subtotal             NUMERIC(18, 2) NOT NULL,
    total                NUMERIC(18, 2) NOT NULL,
    unit                 VARCHAR(20),
    unit_price           NUMERIC(18, 2) NOT NULL,
    line_index           INT            NOT NULL,
    PRIMARY KEY (recurring_invoice_id, line_index),
    CONSTRAINT fko6xvccdlnwj5dlv1uhglxhx1j FOREIGN KEY (recurring_invoice_id) REFERENCES recurring_invoices (id),
    CONSTRAINT recurring_invoice_lines_line_index_check CHECK (line_index >= 0),
    CONSTRAINT recurring_invoice_lines_product_type_check CHECK (product_type IN ('PRODUCT', 'SERVICE')),
    CONSTRAINT ck_recurring_invoice_lines_values
        CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
            AND (NOT itbis_exempt OR itbis_rate = 0))
);

-- ===== Cash register =====
-- Sequences per company: shifts (CAJ-) and register collections (RCJ-) (CashNumberSequence).
CREATE TABLE cash_sequences (
    company_id BIGINT      NOT NULL,
    kind       VARCHAR(20) NOT NULL CHECK (kind IN ('SESSION', 'COLLECTION')),
    last_value BIGINT      NOT NULL CHECK (last_value > 0),
    PRIMARY KEY (company_id, kind)
);

CREATE TABLE cash_sessions (
    id                    UUID           PRIMARY KEY,
    cash_change           NUMERIC(18, 2) NOT NULL,
    cash_received         NUMERIC(18, 2) NOT NULL,
    cash_refunds          NUMERIC(18, 2),
    cash_sales            NUMERIC(18, 2),
    cashier_id            UUID           NOT NULL,
    cashier_name          VARCHAR(200)   NOT NULL,
    close_idempotency_key UUID,
    closed_at             TIMESTAMPTZ(6),
    closed_by             UUID,
    closed_by_name        VARCHAR(200),
    collected             NUMERIC(18, 2) NOT NULL,
    collections_count     INT            NOT NULL,
    company_id            BIGINT         NOT NULL,
    counted_cash          NUMERIC(18, 2),
    difference            NUMERIC(18, 2),
    expires_at            TIMESTAMPTZ(6),
    notes                 VARCHAR(500),
    number                VARCHAR(20)    NOT NULL,
    open_idempotency_key  UUID           NOT NULL,
    opened_at             TIMESTAMPTZ(6) NOT NULL,
    opening_float         NUMERIC(18, 2) NOT NULL,
    other_methods         NUMERIC(18, 2) NOT NULL,
    status                VARCHAR(10)    NOT NULL,
    version               BIGINT         NOT NULL,
    CONSTRAINT cash_sessions_status_check CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT ck_cash_sessions_values
        CHECK (company_id > 0 AND opening_float >= 0 AND (expires_at IS NULL OR expires_at > opened_at)
            AND status IN ('OPEN', 'CLOSED')
            AND (status = 'OPEN' OR (counted_cash IS NOT NULL AND difference IS NOT NULL AND closed_at IS NOT NULL)))
);

CREATE UNIQUE INDEX uk_cash_sessions_company_number ON cash_sessions (company_id, number);

-- A single open shift per user and company (also with two simultaneous openings).
CREATE UNIQUE INDEX uk_cash_sessions_one_open ON cash_sessions (company_id, cashier_id) WHERE status = 'OPEN';

-- Idempotency of opening and close.
CREATE UNIQUE INDEX uk_cash_sessions_open_key ON cash_sessions (company_id, open_idempotency_key);
CREATE UNIQUE INDEX uk_cash_sessions_close_key ON cash_sessions (company_id, close_idempotency_key)
    WHERE close_idempotency_key IS NOT NULL;

-- Shift history.
CREATE INDEX ix_cash_sessions_opened ON cash_sessions (company_id, opened_at DESC);

CREATE TABLE cash_collections (
    id              UUID           PRIMARY KEY,
    applied         NUMERIC(18, 2) NOT NULL,
    change_given    NUMERIC(18, 2) NOT NULL,
    company_id      BIGINT         NOT NULL,
    created_at      TIMESTAMPTZ(6) NOT NULL,
    created_by      UUID           NOT NULL,
    customer_name   VARCHAR(200)   NOT NULL,
    idempotency_key UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    invoice_number  VARCHAR(20)    NOT NULL,
    notes           VARCHAR(500),
    number          VARCHAR(20)    NOT NULL,
    received        NUMERIC(18, 2) NOT NULL,
    session_id      UUID           NOT NULL,
    CONSTRAINT fk_cash_collections_session FOREIGN KEY (session_id) REFERENCES cash_sessions (id),
    CONSTRAINT fk_cash_collections_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id),
    CONSTRAINT ck_cash_collections_values CHECK (applied > 0 AND received >= applied AND change_given >= 0)
);

CREATE UNIQUE INDEX uk_cash_collections_company_number ON cash_collections (company_id, number);
CREATE UNIQUE INDEX uk_cash_collections_company_key ON cash_collections (company_id, idempotency_key);

-- Collections of a shift.
CREATE INDEX ix_cash_collections_session ON cash_collections (company_id, session_id, created_at);

CREATE TABLE cash_collection_tenders (
    collection_id UUID           NOT NULL,
    amount        NUMERIC(18, 2) NOT NULL,
    method        VARCHAR(20)    NOT NULL,
    payment_id    UUID,
    reference     VARCHAR(50),
    "position"    INT            NOT NULL,
    PRIMARY KEY (collection_id, "position"),
    CONSTRAINT fknms9vlmn30ranjje27sqbdqr2 FOREIGN KEY (collection_id) REFERENCES cash_collections (id),
    CONSTRAINT fk_cash_collection_tenders_payment FOREIGN KEY (payment_id) REFERENCES invoice_payments (id),
    CONSTRAINT cash_collection_tenders_position_check CHECK ("position" >= 0),
    CONSTRAINT cash_collection_tenders_method_check CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT ck_cash_collection_tenders_values
        CHECK (amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
            AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL))
);

-- ===== Income and expenses =====
-- Manual movements and copy of the supplier payments. Collections and cash sales are not copied: they are read from
-- invoice_payments and invoices (Movement entity).

-- Sequence of manual movements per company (MovementNumberSequence).
CREATE TABLE movement_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE TABLE manual_movements (
    id                     UUID           PRIMARY KEY,
    account_id             UUID           NOT NULL,
    amount                 NUMERIC(18, 2) NOT NULL,
    category               VARCHAR(100),
    company_id             BIGINT         NOT NULL,
    concept                VARCHAR(200)   NOT NULL,
    created_at             TIMESTAMPTZ(6) NOT NULL,
    created_by             UUID           NOT NULL,
    created_by_name        VARCHAR(200)   NOT NULL,
    movement_date          DATE           NOT NULL,
    destination_account_id UUID,
    idempotency_key        UUID           NOT NULL,
    method                 VARCHAR(20),
    notes                  VARCHAR(500),
    number                 VARCHAR(20)    NOT NULL,
    party                  VARCHAR(200),
    reference              VARCHAR(50),
    type                   VARCHAR(20)    NOT NULL,
    void_reason            VARCHAR(500),
    voided_at              TIMESTAMPTZ(6),
    voided_by              UUID,
    voided_by_name         VARCHAR(200),
    CONSTRAINT fk_manual_movements_account FOREIGN KEY (account_id) REFERENCES money_accounts (id),
    CONSTRAINT fk_manual_movements_destination_account FOREIGN KEY (destination_account_id) REFERENCES money_accounts (id),
    CONSTRAINT manual_movements_type_check CHECK (type IN ('INCOME', 'EXPENSE', 'INTERNAL_TRANSFER')),
    CONSTRAINT manual_movements_method_check CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    CONSTRAINT ck_manual_movements_values
        CHECK (company_id > 0 AND amount > 0
            AND (method IS NULL OR method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL)),
    -- An internal transfer carries two different accounts and neither category nor payment method; an income or expense,
    -- the opposite.
    CONSTRAINT ck_manual_movements_type
        CHECK ((type = 'INTERNAL_TRANSFER' AND destination_account_id IS NOT NULL
                AND destination_account_id <> account_id
                AND category IS NULL AND method IS NULL AND party IS NULL)
            OR (type IN ('INCOME', 'EXPENSE') AND destination_account_id IS NULL
                AND category IS NOT NULL AND method IS NOT NULL)),
    -- Voiding: all four pieces of data or none.
    CONSTRAINT ck_manual_movements_voided
        CHECK (num_nulls(voided_at, voided_by, voided_by_name, void_reason) IN (0, 4))
);

CREATE UNIQUE INDEX uk_manual_movements_company_number ON manual_movements (company_id, number);

-- Idempotent recording: the same key in the company is the same movement (also with two simultaneous submissions).
CREATE UNIQUE INDEX uk_manual_movements_company_idempotency_key ON manual_movements (company_id, idempotency_key);

CREATE INDEX ix_manual_movements_date ON manual_movements (company_id, movement_date);

-- Supporting document of a manual movement (MovementSupport entity): at most one.
CREATE TABLE movement_supports (
    movement_id      UUID           PRIMARY KEY,
    company_id       BIGINT         NOT NULL,
    content          BYTEA          NOT NULL,
    content_type     VARCHAR(50)    NOT NULL,
    file_name        VARCHAR(150)   NOT NULL,
    size             INT            NOT NULL,
    uploaded_at      TIMESTAMPTZ(6) NOT NULL,
    uploaded_by      UUID           NOT NULL,
    uploaded_by_name VARCHAR(200)   NOT NULL,
    CONSTRAINT fk_movement_supports_movement FOREIGN KEY (movement_id) REFERENCES manual_movements (id) ON DELETE CASCADE,
    CONSTRAINT ck_movement_supports_values
        CHECK (company_id > 0 AND size BETWEEN 1 AND 5242880
            AND content_type IN ('application/pdf', 'image/png', 'image/jpeg'))
);

-- Supplier payments and cash purchases received from Purchasing Service through Kafka
-- (purchasing.supplier-payments.v1). The primary key deduplicates redeliveries: they are immutable. In a cash purchase
-- payment_id = purchase_id. The account is missing in the earlier payments; the payment method and the author, in the
-- cash purchases that did not store them.
CREATE TABLE supplier_payment_movements (
    payment_id      UUID PRIMARY KEY,
    company_id      BIGINT NOT NULL CHECK (company_id > 0),
    number          VARCHAR(20) NOT NULL,
    payment_date    DATE NOT NULL,
    concept         VARCHAR(200) NOT NULL,
    category        VARCHAR(100) NOT NULL,
    method          VARCHAR(20) CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    supplier_name   VARCHAR(200) NOT NULL,
    reference       VARCHAR(50),
    notes           VARCHAR(500),
    purchase_id     UUID NOT NULL,
    created_by_name VARCHAR(200),
    created_at      TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL,
    account_id      UUID REFERENCES money_accounts (id),
    -- CREDIT: money the supplier returned (it comes in). DEBIT: what was paid for a debit note.
    note_kind       VARCHAR(10) CHECK (note_kind IN ('CREDIT', 'DEBIT'))
);

CREATE INDEX ix_supplier_payment_movements_date ON supplier_payment_movements (company_id, payment_date);

-- Invalid messages (permanent): they are stored for review and the offset advances. Without a payload: only coordinates.
CREATE TABLE rejected_movement_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);

-- ===== Bank reconciliation =====
CREATE TABLE bank_statement_lines (
    id                 UUID           PRIMARY KEY,
    account_id         UUID           NOT NULL,
    amount             NUMERIC(18, 2) NOT NULL,
    company_id         BIGINT         NOT NULL,
    line_date          DATE           NOT NULL,
    description        VARCHAR(200)   NOT NULL,
    imported_at        TIMESTAMPTZ(6) NOT NULL,
    imported_by        UUID           NOT NULL,
    occurrence         INT            NOT NULL,
    reconciled_at      TIMESTAMPTZ(6),
    reconciled_by_name VARCHAR(200),
    reference          VARCHAR(50)    NOT NULL,
    CONSTRAINT fk_bank_statement_lines_account FOREIGN KEY (account_id) REFERENCES money_accounts (id),
    CONSTRAINT ck_bank_statement_lines_values
        CHECK (company_id > 0 AND amount <> 0 AND occurrence > 0
            AND (reconciled_at IS NULL) = (reconciled_by_name IS NULL))
);

-- Importing the same bank statement again, or one that overlaps, does not duplicate. occurrence tells the identical
-- lines apart.
CREATE UNIQUE INDEX uk_bank_statement_lines
    ON bank_statement_lines (account_id, line_date, amount, description, reference, occurrence);

CREATE TABLE reconciled_movements (
    id          UUID PRIMARY KEY,
    account_id  UUID NOT NULL,
    line_id     UUID NOT NULL,
    movement_id UUID NOT NULL,
    CONSTRAINT fk_reconciled_movements_line FOREIGN KEY (line_id) REFERENCES bank_statement_lines (id)
);

-- A movement is reconciled only once in each account.
CREATE UNIQUE INDEX uk_reconciled_movements ON reconciled_movements (movement_id, account_id);
CREATE INDEX ix_reconciled_movements_line ON reconciled_movements (line_id);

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
