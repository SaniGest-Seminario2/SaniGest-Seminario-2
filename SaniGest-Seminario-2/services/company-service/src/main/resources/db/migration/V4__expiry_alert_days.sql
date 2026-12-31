-- Days before its expiry date at which a lot is warned about, separated by commas; empty = no warning.
ALTER TABLE company_settings ADD COLUMN expiry_alert_days varchar(30) NOT NULL DEFAULT '30,15,7';
