-- The company lets its stock go below zero: it can sell what it has not recorded yet. Off, as until now.
ALTER TABLE company_settings ADD COLUMN allow_negative_stock boolean NOT NULL DEFAULT false;
