-- Accounting needs to know which debt a tax payment settles. The ones from before did not ask for it: they stay without it.
ALTER TABLE manual_movements ADD COLUMN tax_type VARCHAR(10);
ALTER TABLE manual_movements ADD CONSTRAINT ck_manual_movements_tax_type
    CHECK (tax_type IS NULL OR (category IS NOT NULL AND category = 'TAX_PAYMENT'
        AND tax_type IN ('ITBIS', 'IR17', 'IR3', 'TSS', 'ISR', 'OTHER')));
