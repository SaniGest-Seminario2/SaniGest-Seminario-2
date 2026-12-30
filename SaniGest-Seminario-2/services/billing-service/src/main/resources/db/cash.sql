-- Cash register (shifts and register collections): constraints Hibernate does not express. Idempotent (it runs on
-- each startup, after Hibernate's DDL, db/invoices.sql and db/receivables.sql). Spring splits by ';' (no DO
-- blocks).

-- Sequences per company: shifts (CAJ-) and register collections (RCJ-) (CashNumberSequence).
CREATE TABLE IF NOT EXISTS cash_sequences (
    company_id BIGINT NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('SESSION', 'COLLECTION')),
    last_value BIGINT NOT NULL CHECK (last_value > 0),
    PRIMARY KEY (company_id, kind)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_sessions_company_number ON cash_sessions (company_id, number);
CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_collections_company_number ON cash_collections (company_id, number);

-- A single open shift per user and company (also with two simultaneous openings).
CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_sessions_one_open
    ON cash_sessions (company_id, cashier_id) WHERE status = 'OPEN';

-- Idempotency of opening, close and collection.
CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_sessions_open_key ON cash_sessions (company_id, open_idempotency_key);
CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_sessions_close_key
    ON cash_sessions (company_id, close_idempotency_key) WHERE close_idempotency_key IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_cash_collections_company_key ON cash_collections (company_id, idempotency_key);

-- Shift history and collections of a shift.
CREATE INDEX IF NOT EXISTS ix_cash_sessions_opened ON cash_sessions (company_id, opened_at DESC);
CREATE INDEX IF NOT EXISTS ix_cash_collections_session ON cash_collections (company_id, session_id, created_at);
CREATE INDEX IF NOT EXISTS ix_invoices_cash_session ON invoices (cash_session_id) WHERE cash_session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_credit_notes_cash_session
    ON credit_notes (cash_session_id) WHERE cash_session_id IS NOT NULL;

ALTER TABLE cash_collections DROP CONSTRAINT IF EXISTS fk_cash_collections_session;
ALTER TABLE cash_collections ADD CONSTRAINT fk_cash_collections_session
    FOREIGN KEY (session_id) REFERENCES cash_sessions (id);
ALTER TABLE cash_collections DROP CONSTRAINT IF EXISTS fk_cash_collections_invoice;
ALTER TABLE cash_collections ADD CONSTRAINT fk_cash_collections_invoice
    FOREIGN KEY (invoice_id) REFERENCES invoices (id);
ALTER TABLE cash_collection_tenders DROP CONSTRAINT IF EXISTS fk_cash_collection_tenders_payment;
ALTER TABLE cash_collection_tenders ADD CONSTRAINT fk_cash_collection_tenders_payment
    FOREIGN KEY (payment_id) REFERENCES invoice_payments (id);

ALTER TABLE cash_sessions DROP CONSTRAINT IF EXISTS ck_cash_sessions_values;
ALTER TABLE cash_sessions ADD CONSTRAINT ck_cash_sessions_values
    CHECK (company_id > 0 AND opening_float >= 0 AND (expires_at IS NULL OR expires_at > opened_at) AND status IN ('OPEN', 'CLOSED')
        AND (status = 'OPEN' OR (counted_cash IS NOT NULL AND difference IS NOT NULL AND closed_at IS NOT NULL)));

ALTER TABLE cash_collections DROP CONSTRAINT IF EXISTS ck_cash_collections_values;
ALTER TABLE cash_collections ADD CONSTRAINT ck_cash_collections_values
    CHECK (applied > 0 AND received >= applied AND change_given >= 0);

ALTER TABLE cash_collection_tenders DROP CONSTRAINT IF EXISTS ck_cash_collection_tenders_values;
ALTER TABLE cash_collection_tenders ADD CONSTRAINT ck_cash_collection_tenders_values
    CHECK (amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
        AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));
