-- Ingresos y egresos: movimientos manuales y copia de los pagos a proveedores. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate y de db/receivables.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.
-- Los cobros no se copian: se leen de invoice_payments (entidad Movement).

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
ALTER TABLE manual_movements DROP CONSTRAINT IF EXISTS ck_manual_movements_type;
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_type
    CHECK ((type = 'INTERNAL_TRANSFER' AND destination_account IS NOT NULL AND destination_account <> account
            AND category IS NULL AND method IS NULL AND party IS NULL)
        OR (type IN ('INCOME', 'EXPENSE') AND destination_account IS NULL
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
