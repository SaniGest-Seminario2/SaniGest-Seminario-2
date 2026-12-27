-- company_settings: invariantes que Hibernate (ddl-auto) no expresa. Idempotente; se ejecuta en cada arranque despues
-- de la DDL de Hibernate. Refuerzan CompanySettingsValidator: un error de programacion no deja datos fuera de rango.

-- Una configuracion por empresa; se borra con la empresa.
ALTER TABLE company_settings
    DROP CONSTRAINT IF EXISTS fk_company_settings_company,
    ADD CONSTRAINT fk_company_settings_company
        FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE;

-- Ajustes retirados porque no tenian efecto. El saldo de partida es el de cada cuenta de dinero (Billing Service).
ALTER TABLE company_settings
    DROP COLUMN IF EXISTS date_format,
    DROP COLUMN IF EXISTS opening_date,
    DROP COLUMN IF EXISTS opening_cash,
    DROP COLUMN IF EXISTS opening_petty_cash,
    DROP COLUMN IF EXISTS opening_bank,
    DROP COLUMN IF EXISTS opening_cards_receivable,
    DROP COLUMN IF EXISTS main_warehouse_name,
    DROP COLUMN IF EXISTS valuation_method,
    DROP COLUMN IF EXISTS block_sales_without_stock,
    DROP COLUMN IF EXISTS show_logo;

-- La nota de credito ya no se elige: se emite siempre que tenga rango.
ALTER TABLE company_settings DROP CONSTRAINT IF EXISTS ck_company_settings_values;
UPDATE company_settings
SET enabled_receipt_types = array_to_string(array_remove(string_to_array(enabled_receipt_types, ','), 'B04'), ',')
WHERE enabled_receipt_types LIKE '%B04%';

-- Hibernate crea un CHECK por enum al crear la tabla y ddl-auto=update no lo amplia: se sustituyen por los propios.
ALTER TABLE company_settings
    DROP CONSTRAINT IF EXISTS company_settings_invoicing_mode_check,
    ADD CONSTRAINT ck_company_settings_values CHECK (
        version >= 1
        AND fiscal_year_start_month IN (1, 4, 7, 10)
        AND quantity_decimals BETWEEN 0 AND 4
        AND itbis_rate BETWEEN 0 AND 100
        AND invoicing_mode IN ('UNSET', 'ELECTRONIC', 'TRADITIONAL')
        AND enabled_receipt_types ~ '^((B01|B02|B14|B15)(,(B01|B02|B14|B15))*)?$'
        AND default_credit_term_days BETWEEN 1 AND 365
        AND quote_prefix ~ '^[A-Z0-9-]{1,10}$'
        AND receipt_prefix ~ '^[A-Z0-9-]{1,10}$'
        AND updated_at >= created_at);
