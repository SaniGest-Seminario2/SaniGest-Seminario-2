-- Cuentas por pagar y pagos a proveedores: restricciones que Hibernate no expresa. Idempotente (se ejecuta en cada
-- arranque, despues de la DDL de Hibernate y de db/purchases.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.
-- Espejo de db/receivables.sql de billing-service.

-- Correlativo de comprobantes de pago por empresa (SupplierPaymentNumberSequence).
CREATE TABLE IF NOT EXISTS supplier_payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- El numero de comprobante es unico dentro de cada empresa: garantia final del correlativo.
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_payments_company_number ON purchase_payments (company_id, number);

-- Pago idempotente: la misma clave en la empresa es el mismo pago (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_payments_company_idempotency_key
    ON purchase_payments (company_id, idempotency_key);

-- Historial de un registro y "Pagado en el periodo".
CREATE INDEX IF NOT EXISTS ix_purchase_payments_purchase ON purchase_payments (company_id, purchase_id, payment_date);
CREATE INDEX IF NOT EXISTS ix_purchase_payments_date ON purchase_payments (company_id, payment_date);

-- Listado de cuentas por pagar: registros a credito y saldos iniciales, por vencimiento.
DROP INDEX IF EXISTS ix_purchases_company_payables;
CREATE INDEX IF NOT EXISTS ix_purchases_company_open_accounts
    ON purchases (company_id, due_date, number)
    WHERE status IN ('REGISTERED', 'OPENING_BALANCE') AND payment_condition = 'CREDIT';

ALTER TABLE purchase_payments DROP CONSTRAINT IF EXISTS fk_purchase_payments_purchase;
ALTER TABLE purchase_payments ADD CONSTRAINT fk_purchase_payments_purchase
    FOREIGN KEY (purchase_id) REFERENCES purchases (id);

ALTER TABLE purchase_payments DROP CONSTRAINT IF EXISTS ck_purchase_payments_values;
ALTER TABLE purchase_payments ADD CONSTRAINT ck_purchase_payments_values
    CHECK (company_id > 0 AND amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
        AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));

-- Estado de pago coherente con el saldo en los registros, contando sus notas de proveedor.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_payment_status_balance;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_payment_status_balance
    CHECK (payment_status IS NULL
        OR (payment_status = 'PAID' AND balance = 0)
        OR (payment_status = 'PENDING' AND balance = total + COALESCE(debited, 0) - COALESCE(credited, 0))
        OR (payment_status = 'PARTIAL' AND balance > 0
            AND balance < total + COALESCE(debited, 0) - COALESCE(credited, 0)));
