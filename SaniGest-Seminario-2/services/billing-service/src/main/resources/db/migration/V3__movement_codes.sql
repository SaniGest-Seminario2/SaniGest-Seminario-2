-- The categories of the movements were stored with their name in Spanish: they become codes, and each reader sees their
-- name in their language. A name that is not in the list stops the migration: guessing it would change the reports.
DO $$
DECLARE unknown TEXT;
BEGIN
    SELECT string_agg(DISTINCT source || ': ' || category, '; ') INTO unknown FROM (
        SELECT 'manual_movements' AS source, category FROM manual_movements WHERE category NOT IN (
            'Aportación de socios', 'Préstamo recibido', 'Intereses bancarios', 'Otros ingresos',
            'Retiro de socios', 'Amortización de préstamo', 'Comisiones bancarias', 'Pago de impuestos',
            'Otros egresos')
        UNION ALL
        SELECT 'supplier_payment_movements', category FROM supplier_payment_movements WHERE category NOT IN (
            'Compras de mercancía', 'Devoluciones de proveedores', 'Electricidad', 'Alquiler',
            'Internet y telefonía', 'Transporte', 'Mantenimiento', 'Publicidad',
            'Servicios profesionales', 'Otros gastos', 'Equipos informáticos', 'Mobiliario',
            'Maquinaria', 'Vehículos', 'Otros activos', 'Devoluciones de activos')
    ) names;
    IF unknown IS NOT NULL THEN
        RAISE EXCEPTION 'Unknown movement categories: %', unknown;
    END IF;
END $$;

UPDATE manual_movements SET category = CASE category
    WHEN 'Aportación de socios' THEN 'OWNER_CONTRIBUTION'
    WHEN 'Préstamo recibido' THEN 'LOAN_RECEIVED'
    WHEN 'Intereses bancarios' THEN 'BANK_INTEREST'
    WHEN 'Otros ingresos' THEN 'OTHER_INCOME'
    WHEN 'Retiro de socios' THEN 'OWNER_WITHDRAWAL'
    WHEN 'Amortización de préstamo' THEN 'LOAN_REPAYMENT'
    WHEN 'Comisiones bancarias' THEN 'BANK_FEES'
    WHEN 'Pago de impuestos' THEN 'TAX_PAYMENT'
    WHEN 'Otros egresos' THEN 'OTHER_EXPENSE'
    END
WHERE category IS NOT NULL;

UPDATE supplier_payment_movements SET category = CASE category
    WHEN 'Compras de mercancía' THEN 'GOODS_PURCHASE'
    WHEN 'Devoluciones de proveedores' THEN 'SUPPLIER_REFUND'
    WHEN 'Electricidad' THEN 'ELECTRICITY'
    WHEN 'Alquiler' THEN 'RENT'
    WHEN 'Internet y telefonía' THEN 'TELECOM'
    WHEN 'Transporte' THEN 'TRANSPORT'
    WHEN 'Mantenimiento' THEN 'MAINTENANCE'
    WHEN 'Publicidad' THEN 'ADVERTISING'
    WHEN 'Servicios profesionales' THEN 'PROFESSIONAL_SERVICES'
    WHEN 'Otros gastos' THEN 'OTHER_OPERATING_EXPENSE'
    WHEN 'Equipos informáticos' THEN 'IT_EQUIPMENT'
    WHEN 'Mobiliario' THEN 'FURNITURE'
    WHEN 'Maquinaria' THEN 'MACHINERY'
    WHEN 'Vehículos' THEN 'VEHICLES'
    WHEN 'Otros activos' THEN 'OTHER_ASSET'
    WHEN 'Devoluciones de activos' THEN 'ASSET_REFUND'
    END;

ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_category CHECK (category IS NULL
    OR (type = 'INCOME' AND category IN ('OWNER_CONTRIBUTION', 'LOAN_RECEIVED', 'BANK_INTEREST', 'OTHER_INCOME'))
    OR (type = 'EXPENSE' AND category IN ('OWNER_WITHDRAWAL', 'LOAN_REPAYMENT', 'BANK_FEES', 'TAX_PAYMENT', 'OTHER_EXPENSE')));

ALTER TABLE supplier_payment_movements ADD CONSTRAINT ck_supplier_payment_movements_category CHECK (category IN (
        'GOODS_PURCHASE', 'SUPPLIER_REFUND', 'ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE',
        'ADVERTISING', 'PROFESSIONAL_SERVICES', 'OTHER_OPERATING_EXPENSE', 'IT_EQUIPMENT', 'FURNITURE',
        'MACHINERY', 'VEHICLES', 'OTHER_ASSET', 'ASSET_REFUND'));

-- The concept that nobody wrote also was a sentence in Spanish. Now it is empty and the number of the purchase says it.
-- In the earlier ones with a written concept that number is not known.
ALTER TABLE supplier_payment_movements ADD COLUMN source_number VARCHAR(20);
ALTER TABLE supplier_payment_movements ALTER COLUMN concept DROP NOT NULL;

UPDATE supplier_payment_movements SET source_number = substring(concept FROM 'CMP-[0-9]+$'), concept = NULL
WHERE concept ~ (CASE note_kind WHEN 'CREDIT' THEN '^Devolución de ' WHEN 'DEBIT' THEN '^Nota de débito de '
    ELSE '^Pago de ' END || 'CMP-[0-9]+$');

ALTER TABLE supplier_payment_movements ADD CONSTRAINT ck_supplier_payment_movements_concept
    CHECK (concept IS NOT NULL OR source_number IS NOT NULL);
