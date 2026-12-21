-- Compras, gastos y activos: restricciones que Hibernate no expresa. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate). Spring ejecuta el script separado por ';' (sin bloques DO): DROP + ADD mantiene la
-- idempotencia.

-- Correlativo por empresa (PurchaseNumberSequence).
CREATE TABLE IF NOT EXISTS purchase_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- El numero es unico dentro de cada empresa: garantia final del correlativo.
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_number ON purchases (company_id, number);

-- Alta idempotente: la misma clave en la empresa es el mismo registro (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_idempotency_key
    ON purchases (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- Listado por empresa ordenado por fecha del documento y numero.
CREATE INDEX IF NOT EXISTS ix_purchases_company_document_date
    ON purchases (company_id, document_date DESC, number DESC);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_company_id_positive;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_company_id_positive CHECK (company_id > 0);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_amounts;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_amounts
    CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0 AND balance <= total);

-- Vencimiento: obligatorio con CREDIT (no anterior al documento); sin vencimiento con CASH (misma regla que
-- PurchasePolicy).
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_due_date;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_due_date
    CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= document_date)
        OR (payment_condition = 'CASH' AND due_date IS NULL));

-- Un borrador no tiene estado de pago; un registro siempre.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_payment_status;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_payment_status
    CHECK ((status = 'DRAFT' AND payment_status IS NULL) OR (status = 'REGISTERED' AND payment_status IS NOT NULL));

ALTER TABLE purchase_lines DROP CONSTRAINT IF EXISTS ck_purchase_lines_values;
ALTER TABLE purchase_lines ADD CONSTRAINT ck_purchase_lines_values
    CHECK (quantity > 0 AND unit_cost >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100);
