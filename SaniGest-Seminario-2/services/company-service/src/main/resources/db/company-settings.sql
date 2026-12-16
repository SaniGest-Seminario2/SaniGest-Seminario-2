-- company_settings: invariantes que Hibernate (ddl-auto) no expresa. Idempotente; se ejecuta en cada arranque despues
-- de la DDL de Hibernate. Refuerzan CompanySettingsValidator: un error de programacion no deja datos fuera de rango.

-- Una configuracion por empresa; se borra con la empresa.
ALTER TABLE company_settings
    DROP CONSTRAINT IF EXISTS fk_company_settings_company,
    ADD CONSTRAINT fk_company_settings_company
        FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE;

-- Hibernate crea un CHECK por enum al crear la tabla y ddl-auto=update no lo amplia: se sustituyen por los propios.
ALTER TABLE company_settings
    DROP CONSTRAINT IF EXISTS company_settings_date_format_check,
    DROP CONSTRAINT IF EXISTS company_settings_invoicing_mode_check,
    DROP CONSTRAINT IF EXISTS company_settings_valuation_method_check,
    DROP CONSTRAINT IF EXISTS ck_company_settings_values,
    ADD CONSTRAINT ck_company_settings_values CHECK (
        version >= 1
        AND fiscal_year_start_month IN (1, 4, 7, 10)
        AND quantity_decimals BETWEEN 0 AND 4
        AND date_format IN ('DD_MM_YYYY', 'YYYY_MM_DD')
        AND itbis_rate BETWEEN 0 AND 100
        AND invoicing_mode IN ('UNSET', 'ELECTRONIC', 'TRADITIONAL')
        AND enabled_receipt_types ~ '^((B01|B02|B04|B14|B15)(,(B01|B02|B04|B14|B15))*)?$'
        AND opening_cash >= 0 AND opening_petty_cash >= 0 AND opening_bank >= 0 AND opening_cards_receivable >= 0
        AND default_credit_term_days BETWEEN 1 AND 365
        AND valuation_method IN ('UNSET', 'WEIGHTED_AVERAGE', 'FIFO')
        AND char_length(btrim(main_warehouse_name)) > 0
        AND quote_prefix ~ '^[A-Z0-9-]{1,10}$'
        AND receipt_prefix ~ '^[A-Z0-9-]{1,10}$'
        AND updated_at >= created_at);
