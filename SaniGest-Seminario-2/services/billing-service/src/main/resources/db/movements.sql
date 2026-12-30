-- Income and expenses: manual movements and copy of the supplier payments. Idempotent (it runs on each startup, after
-- Hibernate's DDL and db/receivables.sql). Spring splits by ';' (no DO blocks): DROP + ADD.
-- Collections and cash sales are not copied: they are read from invoice_payments and invoices (Movement entity).

-- Money accounts per company. Only the initial ones carry the code (MoneyAccountRepository.insertDefaults).
CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_name ON money_accounts (company_id, lower(name));

CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_code ON money_accounts (company_id, code);

-- Opening balance: amount and date, or neither.
ALTER TABLE money_accounts DROP CONSTRAINT IF EXISTS ck_money_accounts_starting_balance;
ALTER TABLE money_accounts ADD CONSTRAINT ck_money_accounts_starting_balance
    CHECK ((starting_balance IS NULL) = (starting_date IS NULL) AND (starting_balance IS NULL OR starting_balance >= 0));

-- Migration from the fixed list: until now the accounts were a text in manual_movements.account. to_jsonb allows
-- reading those columns without failing when they no longer exist. It only affects companies with movements not
-- migrated yet.
INSERT INTO money_accounts (id, company_id, code, name, type, active, created_at)
SELECT gen_random_uuid(), c.company_id, d.code, d.name, d.type, TRUE, now()
FROM (SELECT DISTINCT company_id FROM manual_movements WHERE account_id IS NULL) c
CROSS JOIN (VALUES ('GENERAL_CASH', 'Caja general', 'CASH'), ('PETTY_CASH', 'Caja chica', 'CASH'),
                   ('BANCO_POPULAR', 'Banco Popular', 'BANK'), ('BANRESERVAS', 'Banreservas', 'BANK'),
                   ('CARDS_RECEIVABLE', 'Tarjetas por liquidar', 'CARD')) AS d (code, name, type)
ON CONFLICT DO NOTHING;

ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_type;

UPDATE manual_movements m SET destination_account_id = a.id FROM money_accounts a
WHERE m.account_id IS NULL AND a.company_id = m.company_id AND a.code = to_jsonb(m) ->> 'destination_account';

UPDATE manual_movements m SET account_id = a.id FROM money_accounts a
WHERE m.account_id IS NULL AND a.company_id = m.company_id AND a.code = to_jsonb(m) ->> 'account';

-- If a row were left without migrating, this fails and the service does not start: the old columns are not lost.
ALTER TABLE manual_movements ALTER COLUMN account_id SET NOT NULL;
ALTER TABLE manual_movements DROP COLUMN IF EXISTS account;
ALTER TABLE manual_movements DROP COLUMN IF EXISTS destination_account;

ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS fk_manual_movements_account;
ALTER TABLE manual_movements ADD CONSTRAINT fk_manual_movements_account
    FOREIGN KEY (account_id) REFERENCES money_accounts (id);
ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS fk_manual_movements_destination_account;
ALTER TABLE manual_movements ADD CONSTRAINT fk_manual_movements_destination_account
    FOREIGN KEY (destination_account_id) REFERENCES money_accounts (id);

-- Account of the collections and of the cash sales. It is NULL in what was recorded before it was requested: it is not made up.
ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS fk_invoice_payments_account;
ALTER TABLE invoice_payments ADD CONSTRAINT fk_invoice_payments_account
    FOREIGN KEY (account_id) REFERENCES money_accounts (id);
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS fk_invoices_payment_account;
ALTER TABLE invoices ADD CONSTRAINT fk_invoices_payment_account
    FOREIGN KEY (payment_account_id) REFERENCES money_accounts (id);

-- Payment method and account only in the cash ones; in an issued one, both or neither (the earlier ones).
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_cash_payment;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_cash_payment
    CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
        AND (payment_condition = 'CASH'
            OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
        AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL)));

-- Sequence of manual movements per company (MovementNumberSequence).
CREATE TABLE IF NOT EXISTS movement_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_manual_movements_company_number ON manual_movements (company_id, number);

-- Idempotent recording: the same key in the company is the same movement (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_manual_movements_company_idempotency_key
    ON manual_movements (company_id, idempotency_key);

CREATE INDEX IF NOT EXISTS ix_manual_movements_date ON manual_movements (company_id, movement_date);

ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_values;
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_values
    CHECK (company_id > 0 AND amount > 0
        AND (method IS NULL OR method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));

-- An internal transfer carries two different accounts and neither category nor payment method; an income or expense, the
-- opposite.
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_type
    CHECK ((type = 'INTERNAL_TRANSFER' AND destination_account_id IS NOT NULL AND destination_account_id <> account_id
            AND category IS NULL AND method IS NULL AND party IS NULL)
        OR (type IN ('INCOME', 'EXPENSE') AND destination_account_id IS NULL
            AND category IS NOT NULL AND method IS NOT NULL));

-- Voiding: all four pieces of data or none.
ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_voided;
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_voided
    CHECK (num_nulls(voided_at, voided_by, voided_by_name, void_reason) IN (0, 4));

-- Supporting document of a manual movement (MovementSupport entity): at most one.
ALTER TABLE movement_supports DROP CONSTRAINT IF EXISTS fk_movement_supports_movement;
ALTER TABLE movement_supports ADD CONSTRAINT fk_movement_supports_movement
    FOREIGN KEY (movement_id) REFERENCES manual_movements (id) ON DELETE CASCADE;
ALTER TABLE movement_supports DROP CONSTRAINT IF EXISTS ck_movement_supports_values;
ALTER TABLE movement_supports ADD CONSTRAINT ck_movement_supports_values
    CHECK (company_id > 0 AND size BETWEEN 1 AND 5242880
        AND content_type IN ('application/pdf', 'image/png', 'image/jpeg'));

-- Supplier payments and cash purchases received from Purchasing Service through Kafka
-- (purchasing.supplier-payments.v1).
-- The primary key deduplicates redeliveries: they are immutable. In a cash purchase payment_id = purchase_id.
CREATE TABLE IF NOT EXISTS supplier_payment_movements (
    payment_id      UUID PRIMARY KEY,
    company_id      BIGINT NOT NULL CHECK (company_id > 0),
    number          VARCHAR(20) NOT NULL,
    payment_date    DATE NOT NULL,
    concept         VARCHAR(200) NOT NULL,
    category        VARCHAR(100) NOT NULL,
    method          VARCHAR(20) NOT NULL CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')),
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    supplier_name   VARCHAR(200) NOT NULL,
    reference       VARCHAR(50),
    notes           VARCHAR(500),
    purchase_id     UUID NOT NULL,
    created_by_name VARCHAR(200) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL
);

-- The account is missing in the earlier payments; the payment method and the author, in the cash purchases that did not store
-- them.
ALTER TABLE supplier_payment_movements ADD COLUMN IF NOT EXISTS account_id UUID REFERENCES money_accounts (id);
-- CREDIT: money the supplier returned (it comes in). DEBIT: what was paid for a debit note.
ALTER TABLE supplier_payment_movements ADD COLUMN IF NOT EXISTS note_kind VARCHAR(10)
    CHECK (note_kind IN ('CREDIT', 'DEBIT'));
ALTER TABLE supplier_payment_movements ALTER COLUMN method DROP NOT NULL;
ALTER TABLE supplier_payment_movements ALTER COLUMN created_by_name DROP NOT NULL;

CREATE INDEX IF NOT EXISTS ix_supplier_payment_movements_date ON supplier_payment_movements (company_id, payment_date);

-- Invalid messages (permanent): they are stored for review and the offset advances. Without a payload: only coordinates.
CREATE TABLE IF NOT EXISTS rejected_movement_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);
