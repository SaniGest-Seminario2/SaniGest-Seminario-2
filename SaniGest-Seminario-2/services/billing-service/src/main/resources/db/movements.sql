-- Ingresos y egresos: movimientos manuales y copia de los pagos a proveedores. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate y de db/receivables.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.
-- Los cobros y las ventas de contado no se copian: se leen de invoice_payments e invoices (entidad Movement).

-- Cuentas de dinero por empresa. El codigo solo lo llevan las iniciales (MoneyAccountRepository.insertDefaults).
CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_name ON money_accounts (company_id, lower(name));

CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_code ON money_accounts (company_id, code);

-- Saldo de partida: importe y fecha, o ninguno de los dos.
ALTER TABLE money_accounts DROP CONSTRAINT IF EXISTS ck_money_accounts_starting_balance;
ALTER TABLE money_accounts ADD CONSTRAINT ck_money_accounts_starting_balance
    CHECK ((starting_balance IS NULL) = (starting_date IS NULL) AND (starting_balance IS NULL OR starting_balance >= 0));

-- Migracion de la lista fija: hasta aqui las cuentas eran un texto en manual_movements.account. to_jsonb permite leer
-- esas columnas sin fallar cuando ya no existen. Solo afecta a empresas con movimientos sin migrar.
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

-- Si quedara una fila sin migrar, esto falla y el servicio no arranca: las columnas antiguas no se pierden.
ALTER TABLE manual_movements ALTER COLUMN account_id SET NOT NULL;
ALTER TABLE manual_movements DROP COLUMN IF EXISTS account;
ALTER TABLE manual_movements DROP COLUMN IF EXISTS destination_account;

ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS fk_manual_movements_account;
ALTER TABLE manual_movements ADD CONSTRAINT fk_manual_movements_account
    FOREIGN KEY (account_id) REFERENCES money_accounts (id);
ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS fk_manual_movements_destination_account;
ALTER TABLE manual_movements ADD CONSTRAINT fk_manual_movements_destination_account
    FOREIGN KEY (destination_account_id) REFERENCES money_accounts (id);

-- Cuenta de los cobros y de las ventas de contado. Es NULL en lo registrado antes de pedirla: no se inventa.
ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS fk_invoice_payments_account;
ALTER TABLE invoice_payments ADD CONSTRAINT fk_invoice_payments_account
    FOREIGN KEY (account_id) REFERENCES money_accounts (id);
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS fk_invoices_payment_account;
ALTER TABLE invoices ADD CONSTRAINT fk_invoices_payment_account
    FOREIGN KEY (payment_account_id) REFERENCES money_accounts (id);

-- Medio y cuenta solo en las de contado; en una emitida, ambos o ninguno (las anteriores).
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_cash_payment;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_cash_payment
    CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
        AND (payment_condition = 'CASH'
            OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
        AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL)));

-- Correlativo de movimientos manuales por empresa (MovementNumberSequence).
CREATE TABLE IF NOT EXISTS movement_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_manual_movements_company_number ON manual_movements (company_id, number);

-- Registro idempotente: la misma clave en la empresa es el mismo movimiento (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_manual_movements_company_idempotency_key
    ON manual_movements (company_id, idempotency_key);

CREATE INDEX IF NOT EXISTS ix_manual_movements_date ON manual_movements (company_id, movement_date);

ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_values;
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_values
    CHECK (company_id > 0 AND amount > 0
        AND (method IS NULL OR method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));

-- Una transferencia interna lleva dos cuentas distintas y ni categoria ni medio; un ingreso o egreso, al reves.
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_type
    CHECK ((type = 'INTERNAL_TRANSFER' AND destination_account_id IS NOT NULL AND destination_account_id <> account_id
            AND category IS NULL AND method IS NULL AND party IS NULL)
        OR (type IN ('INCOME', 'EXPENSE') AND destination_account_id IS NULL
            AND category IS NOT NULL AND method IS NOT NULL));

-- Anulacion: los cuatro datos o ninguno.
ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_voided;
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_voided
    CHECK (num_nulls(voided_at, voided_by, voided_by_name, void_reason) IN (0, 4));

-- Soporte de un movimiento manual (entidad MovementSupport): como mucho uno.
ALTER TABLE movement_supports DROP CONSTRAINT IF EXISTS fk_movement_supports_movement;
ALTER TABLE movement_supports ADD CONSTRAINT fk_movement_supports_movement
    FOREIGN KEY (movement_id) REFERENCES manual_movements (id) ON DELETE CASCADE;
ALTER TABLE movement_supports DROP CONSTRAINT IF EXISTS ck_movement_supports_values;
ALTER TABLE movement_supports ADD CONSTRAINT ck_movement_supports_values
    CHECK (company_id > 0 AND size BETWEEN 1 AND 5242880
        AND content_type IN ('application/pdf', 'image/png', 'image/jpeg'));

-- Pagos a proveedores y compras de contado recibidos de Purchasing Service por Kafka (purchasing.supplier-payments.v1).
-- La clave primaria deduplica reentregas: son inmutables. En una compra de contado payment_id = purchase_id.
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

-- La cuenta falta en los pagos anteriores; el medio y el autor, en las compras de contado que no los guardaron.
ALTER TABLE supplier_payment_movements ADD COLUMN IF NOT EXISTS account_id UUID REFERENCES money_accounts (id);
-- CREDIT: dinero que devolvio el proveedor (entra). DEBIT: lo pagado por una nota de debito.
ALTER TABLE supplier_payment_movements ADD COLUMN IF NOT EXISTS note_kind VARCHAR(10)
    CHECK (note_kind IN ('CREDIT', 'DEBIT'));
ALTER TABLE supplier_payment_movements ALTER COLUMN method DROP NOT NULL;
ALTER TABLE supplier_payment_movements ALTER COLUMN created_by_name DROP NOT NULL;

CREATE INDEX IF NOT EXISTS ix_supplier_payment_movements_date ON supplier_payment_movements (company_id, payment_date);

-- Mensajes invalidos (permanentes): se guardan para revision y el offset avanza. Sin payload: solo coordenadas.
CREATE TABLE IF NOT EXISTS rejected_movement_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);
