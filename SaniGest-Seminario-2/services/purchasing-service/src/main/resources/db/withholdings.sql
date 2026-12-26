-- Retenciones a proveedores: tasas con su vigencia y restricciones. Idempotente (se ejecuta en cada arranque, despues de
-- la DDL de Hibernate y de db/payables.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.

-- Porcentaje sobre los servicios sin ITBIS (ISR_*) o sobre el ITBIS facturado (ITBIS_*). Un cambio de tasa es una fila
-- nueva con su fecha: la anterior sigue valiendo para los pagos de antes.
CREATE TABLE IF NOT EXISTS withholding_rates (
    concept    VARCHAR(30) NOT NULL,
    valid_from DATE NOT NULL,
    rate       NUMERIC(5, 2) NOT NULL CHECK (rate > 0 AND rate <= 100),
    PRIMARY KEY (concept, valid_from)
);

-- ISR: Codigo Tributario art. 309 y, desde el 2026-07-01, Ley 30-26 (tecnicos: 15 % sobre el 20 % del pago = 3 %).
-- Leidas en fuentes secundarias que citan a la DGII. ITBIS: Reglamento 293-11 art. 25, Normas 02-05 y 07-09.
-- DO NOTHING: una tasa corregida a mano en la base no se pisa.
INSERT INTO withholding_rates (concept, valid_from, rate) VALUES
    ('ISR_RENT', DATE '2012-01-01', 10), ('ISR_RENT', DATE '2026-07-01', 15),
    ('ISR_FEES', DATE '2012-01-01', 10), ('ISR_FEES', DATE '2026-07-01', 15),
    ('ISR_OTHER', DATE '2012-01-01', 10), ('ISR_OTHER', DATE '2026-07-01', 15),
    ('ISR_TECHNICAL', DATE '2012-01-01', 2), ('ISR_TECHNICAL', DATE '2026-07-01', 3),
    ('ITBIS_INDIVIDUAL', DATE '2012-01-01', 100),
    ('ITBIS_PROFESSIONAL', DATE '2012-01-01', 30),
    ('ITBIS_SECURITY', DATE '2012-01-01', 100)
ON CONFLICT DO NOTHING;

-- Cada impuesto, con sus cuatro datos o ninguno; un pago siempre mueve algo de dinero.
ALTER TABLE purchase_payments DROP CONSTRAINT IF EXISTS ck_purchase_payments_withholding;
ALTER TABLE purchase_payments ADD CONSTRAINT ck_purchase_payments_withholding
    CHECK (num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)
        AND num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)
        AND COALESCE(isr_amount, 0) >= 0 AND COALESCE(itbis_amount, 0) >= 0
        AND COALESCE(isr_amount, 0) + COALESCE(itbis_amount, 0) < amount);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_withholding;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_withholding
    CHECK (num_nulls(isr_concept, isr_rate, isr_base, isr_amount) IN (0, 4)
        AND num_nulls(itbis_concept, itbis_rate, itbis_base, itbis_amount) IN (0, 4)
        AND (isr_concept IS NULL AND itbis_concept IS NULL
            OR (status = 'REGISTERED' AND payment_condition = 'CASH'))
        AND COALESCE(isr_withheld, 0) >= 0 AND COALESCE(itbis_withheld, 0) >= 0);
