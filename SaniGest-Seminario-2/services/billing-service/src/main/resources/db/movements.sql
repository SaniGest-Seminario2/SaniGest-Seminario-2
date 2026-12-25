-- Ingresos y egresos: movimientos manuales y copia de los pagos a proveedores. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate y de db/receivables.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.
-- Los cobros no se copian: se leen de invoice_payments (entidad Movement).

-- Cuentas de dinero por empresa. El codigo solo lo llevan las iniciales (MoneyAccountRepository.insertDefaults).
CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_name ON money_accounts (company_id, lower(name));

CREATE UNIQUE INDEX IF NOT EXISTS uk_money_accounts_company_code ON money_accounts (company_id, code);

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

-- Pagos a proveedores recibidos de Purchasing Service por Kafka (purchasing.supplier-payments.v1). La clave primaria
-- deduplica reentregas: un pago es inmutable.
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
