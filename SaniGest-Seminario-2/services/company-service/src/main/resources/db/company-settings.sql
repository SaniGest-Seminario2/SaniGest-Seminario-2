-- company_settings: invariants Hibernate (ddl-auto) does not express. Idempotent; it runs on each startup after
-- Hibernate's DDL. They reinforce CompanySettingsValidator: a programming error does not leave data out of range.

-- One configuration per company; it is deleted with the company.
ALTER TABLE company_settings
    DROP CONSTRAINT IF EXISTS fk_company_settings_company,
    ADD CONSTRAINT fk_company_settings_company
        FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE;

-- Settings removed because they had no effect. The opening balance is that of each money account (Billing Service).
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

-- The credit note is no longer chosen: it is always issued as long as it has a range.
ALTER TABLE company_settings DROP CONSTRAINT IF EXISTS ck_company_settings_values;
UPDATE company_settings
SET enabled_receipt_types = array_to_string(array_remove(string_to_array(enabled_receipt_types, ','), 'B04'), ',')
WHERE enabled_receipt_types LIKE '%B04%';

-- Hibernate creates one CHECK per enum when creating the table and ddl-auto=update does not extend it: they are replaced with our
-- own.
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
